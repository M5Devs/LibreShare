import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

/// Service type every LibreShare host advertises on the local network.
const String libreshareServiceType = '_libreshare._tcp.local';

/// Port the mDNS protocol listens on (RFC 6762).
const int mdnsPort = 5353;

/// IPv4 multicast group mDNS queries and responses are sent to.
final InternetAddress mdnsGroup = InternetAddress('224.0.0.251');

/// Encodes [name] as a sequence of length-prefixed DNS labels.
Uint8List encodeDnsName(String name) {
  final builder = BytesBuilder(copy: false);
  for (final label in name.split('.')) {
    if (label.isEmpty) continue;
    final bytes = utf8.encode(label);
    builder.addByte(bytes.length);
    builder.add(bytes);
  }
  builder.addByte(0);
  return builder.takeBytes();
}

/// Builds an unsolicited mDNS announcement describing one LibreShare room.
///
/// The answer section carries the four records a browser needs to reach the
/// host: the PTR that lists the service, the SRV with host and port, a TXT
/// with the human-readable name, and the A record with the address to dial.
Uint8List buildAnnouncement({
  required String instanceName,
  required String hostName,
  required int port,
  required String address,
  Duration ttl = const Duration(seconds: 120),
}) {
  final instance = encodeDnsName(instanceName);
  final service = encodeDnsName(libreshareServiceType);
  final host = encodeDnsName(hostName);
  final ip = InternetAddress(address).rawAddress;
  final ttlSeconds = ttl.inSeconds;

  final builder = BytesBuilder(copy: false);
  _writeUint16(builder, 0); // transaction id
  _writeUint16(builder, 0x8400); // authoritative response
  _writeUint16(builder, 0); // questions
  _writeUint16(builder, 4); // answers
  _writeUint16(builder, 0); // authority
  _writeUint16(builder, 0); // additional

  _writeRecord(builder, service,
      type: _typePtr, ttl: ttlSeconds, data: instance, cacheFlush: false);

  final srv = BytesBuilder(copy: false);
  _writeUint16(srv, 0); // priority
  _writeUint16(srv, 0); // weight
  _writeUint16(srv, port);
  srv.add(host);
  _writeRecord(builder, instance, type: _typeSrv, ttl: ttlSeconds, data: srv.takeBytes());

  final label = instanceName.split('.').first;
  final txt = BytesBuilder(copy: false)
    ..addByte(5 + utf8.encode(label).length)
    ..add(utf8.encode('name=$label'));
  _writeRecord(builder, instance, type: _typeTxt, ttl: ttlSeconds, data: txt.takeBytes());

  _writeRecord(builder, host, type: _typeA, ttl: ttlSeconds, data: ip);

  return builder.takeBytes();
}

const int _typeA = 1;
const int _typePtr = 12;
const int _typeTxt = 16;
const int _typeSrv = 33;

void _writeRecord(
  BytesBuilder builder,
  Uint8List name, {
  required int type,
  required int ttl,
  required List<int> data,
  bool cacheFlush = true,
}) {
  builder.add(name);
  _writeUint16(builder, type);
  // The top bit marks the record unique so listeners drop stale copies.
  _writeUint16(builder, cacheFlush ? 0x8001 : 0x0001);
  _writeUint32(builder, ttl);
  _writeUint16(builder, data.length);
  builder.add(data);
}

void _writeUint16(BytesBuilder builder, int value) {
  final data = ByteData(2)..setUint16(0, value, Endian.big);
  builder.add(data.buffer.asUint8List());
}

void _writeUint32(BytesBuilder builder, int value) {
  final data = ByteData(4)..setUint32(0, value, Endian.big);
  builder.add(data.buffer.asUint8List());
}

/// Returns the names asked about in an mDNS query packet.
///
/// Responses (the QR bit set) and malformed packets yield an empty list. Name
/// compression pointers are followed, since a client may compress the second
/// and later questions of a packet.
List<String> parseQuestionNames(Uint8List packet) {
  if (packet.length < 12) return const [];
  if (packet[2] & 0x80 != 0) return const [];

  final questionCount = (packet[4] << 8) | packet[5];
  final names = <String>[];
  var offset = 12;

  for (var i = 0; i < questionCount && offset < packet.length; i++) {
    final read = _readName(packet, offset);
    if (read == null) break;
    names.add(read.name);
    offset = read.next + 4; // type + class
  }
  return names;
}

_NameRead? _readName(Uint8List data, int start) {
  final labels = <String>[];
  var offset = start;
  var next = -1;
  var jumps = 0;

  while (offset < data.length) {
    final length = data[offset];
    if (length == 0) {
      offset += 1;
      break;
    }
    if (length & 0xC0 == 0xC0) {
      if (offset + 1 >= data.length) return null;
      if (next < 0) next = offset + 2;
      offset = ((length & 0x3F) << 8) | data[offset + 1];
      if (++jumps > 8) return null;
      continue;
    }
    if (offset + 1 + length > data.length) return null;
    labels.add(utf8.decode(
      data.sublist(offset + 1, offset + 1 + length),
      allowMalformed: true,
    ));
    offset += 1 + length;
  }

  return _NameRead(labels.join('.'), next >= 0 ? next : offset);
}

class _NameRead {
  const _NameRead(this.name, this.next);

  final String name;
  final int next;
}

/// Publishes this device as `_libreshare._tcp` on the local network.
///
/// `multicast_dns` only performs queries, so the responder half lives here: it
/// joins the mDNS group, answers questions about the room, and re-announces
/// every 30 s so peers that cache the record keep it fresh.
class MdnsAdvertiser {
  MdnsAdvertiser({
    required this.deviceName,
    required this.port,
    required this.address,
    String? hostLabel,
  }) : hostLabel = hostLabel ?? sanitizeHostLabel(deviceName);

  /// Human-readable name shown in the peer list.
  final String deviceName;

  /// Host label without the `.local` suffix.
  final String hostLabel;

  final int port;

  /// IPv4 address peers should dial.
  final String address;

  RawDatagramSocket? _socket;
  Timer? _announceTimer;

  String get instanceName => '$deviceName.$libreshareServiceType';

  String get hostName => '$hostLabel.local';

  bool get isRunning => _socket != null;

  /// Binds the responder and sends the first announcement.
  ///
  /// Best effort: a device that refuses multicast (or a port already held
  /// without `SO_REUSEPORT`) simply does not advertise; nothing else breaks.
  Future<void> start() async {
    if (_socket != null) return;
    RawDatagramSocket? socket;
    try {
      socket = await RawDatagramSocket.bind(
        InternetAddress.anyIPv4,
        mdnsPort,
        reuseAddress: true,
        reusePort: true,
      );
      for (final interface in await NetworkInterface.list(
        type: InternetAddressType.IPv4,
        includeLinkLocal: false,
      )) {
        try {
          socket.joinMulticast(mdnsGroup, interface);
        } catch (_) {
          // Interface without multicast (VPN, loopback): skip it.
        }
      }
      socket.listen(
        _handleDatagram,
        onError: (_) {},
        cancelOnError: false,
      );
    } catch (_) {
      try {
        socket?.close();
      } catch (_) {}
      return;
    }

    _socket = socket;
    announce();
    _announceTimer?.cancel();
    _announceTimer = Timer.periodic(const Duration(seconds: 30), (_) => announce());
  }

  /// Sends the full record set to the multicast group.
  void announce() {
    final socket = _socket;
    if (socket == null) return;
    try {
      final packet = buildAnnouncement(
        instanceName: instanceName,
        hostName: hostName,
        port: port,
        address: address,
      );
      socket.send(packet, mdnsGroup, mdnsPort);
    } catch (_) {
      // A closed socket or a network that went away; the next tick retries.
    }
  }

  void _handleDatagram(RawSocketEvent event) {
    final socket = _socket;
    if (socket == null || event != RawSocketEvent.read) return;

    final datagram = socket.receive();
    if (datagram == null) return;

    final questions = parseQuestionNames(datagram.data);
    if (questions.isEmpty) return;

    final ours = {instanceName.toLowerCase(), hostName.toLowerCase(), libreshareServiceType};
    if (!questions.any((question) => ours.contains(question.toLowerCase()))) {
      return;
    }
    announce();
  }

  Future<void> stop() async {
    _announceTimer?.cancel();
    _announceTimer = null;
    final socket = _socket;
    _socket = null;
    try {
      socket?.close();
    } catch (_) {}
  }
}

/// Turns a device name into a legal DNS label, e.g. `Pixel 7` → `pixel-7`.
String sanitizeHostLabel(String deviceName) {
  var label = deviceName
      .toLowerCase()
      .replaceAll(RegExp(r'[^a-z0-9-]+'), '-')
      .replaceAll(RegExp(r'-{2,}'), '-')
      .replaceAll(RegExp(r'^-+|-+$'), '');
  if (label.isEmpty) label = 'device';
  if (label.length > 40) label = label.substring(0, 40);
  return 'libreshare-$label';
}
