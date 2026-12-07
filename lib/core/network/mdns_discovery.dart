import 'dart:async';

import 'package:multicast_dns/multicast_dns.dart';

import 'mdns_advertiser.dart';

/// A LibreShare room found on the local network.
class DiscoveredPeer {
  const DiscoveredPeer({
    required this.name,
    required this.host,
    required this.port,
    required this.url,
  });

  /// Human-readable device name.
  final String name;

  /// IPv4 address of the host.
  final String host;

  final int port;

  /// Base URL of the host's embedded server.
  final String url;

  @override
  bool operator ==(Object other) =>
      other is DiscoveredPeer &&
      other.name == name &&
      other.host == host &&
      other.port == port;

  @override
  int get hashCode => Object.hash(name, host, port);

  @override
  String toString() => 'DiscoveredPeer($name, $url)';
}

/// Keeps the list of visible peers: one entry per address, and none for us.
class PeerRegistry {
  PeerRegistry({this.timeout = const Duration(seconds: 90)});

  /// A peer that has not been seen for this long is dropped.
  final Duration timeout;

  final Map<String, _TrackedPeer> _peers = <String, _TrackedPeer>{};

  /// This device's own address and port, so its announcements are ignored.
  String? selfHost;
  int? selfPort;

  List<DiscoveredPeer> get peers =>
      List<DiscoveredPeer>.unmodifiable(_peers.values.map((tracked) => tracked.peer));

  bool get isEmpty => _peers.isEmpty;

  /// Records a sighting of [peer]. Returns true when the visible list changed.
  bool record(DiscoveredPeer peer, DateTime seenAt) {
    if (peer.host == selfHost && peer.port == selfPort) return false;

    final key = '${peer.host}:${peer.port}';
    final existing = _peers[key];
    _peers[key] = _TrackedPeer(peer: peer, lastSeen: seenAt);
    return existing == null || existing.peer != peer;
  }

  /// Drops peers last seen more than [timeout] before [now].
  /// Returns true when the visible list changed.
  bool prune(DateTime now) {
    final before = _peers.length;
    _peers.removeWhere((_, tracked) => now.difference(tracked.lastSeen) > timeout);
    return _peers.length != before;
  }

  void clear() => _peers.clear();
}

class _TrackedPeer {
  _TrackedPeer({required this.peer, required this.lastSeen});

  final DiscoveredPeer peer;
  final DateTime lastSeen;
}

/// Finds and advertises LibreShare rooms with mDNS.
///
/// Discovery is a best-effort background task: networks without multicast (or
/// with client isolation) simply return no peers, and no error ever reaches the
/// user. [startDiscovery] is safe to call repeatedly; overlapping calls are
/// dropped.
class MdnsDiscovery {
  final PeerRegistry _registry = PeerRegistry();
  final StreamController<List<DiscoveredPeer>> _peersController =
      StreamController<List<DiscoveredPeer>>.broadcast();

  MDnsClient? _client;
  MdnsAdvertiser? _advertiser;
  bool _discovering = false;
  bool _disposed = false;

  Stream<List<DiscoveredPeer>> get peersStream => _peersController.stream;

  List<DiscoveredPeer> get currentPeers => _registry.peers;

  /// Announces this device as `_libreshare._tcp` for as long as it hosts.
  ///
  /// [address] is the IPv4 address peers should dial; without it there is
  /// nothing useful to announce and advertising is skipped.
  Future<void> startAdvertising(
    String deviceName,
    int port, {
    String? address,
  }) async {
    if (address == null || address.isEmpty) return;

    await _advertiser?.stop();
    final advertiser = MdnsAdvertiser(
      deviceName: deviceName,
      port: port,
      address: address,
    );
    await advertiser.start();
    if (_disposed) {
      await advertiser.stop();
      return;
    }
    _advertiser = advertiser;
    _registry
      ..selfHost = address
      ..selfPort = port;
  }

  /// Browses the network for peers and refreshes the cached list.
  Future<void> startDiscovery() async {
    if (_discovering || _disposed) return;
    _discovering = true;

    try {
      final client = _client ??= MDnsClient();
      await client.start();

      final services = <String>[];
      await for (final ptr in client.lookup<PtrResourceRecord>(
        ResourceRecordQuery.serverPointer(libreshareServiceType),
        timeout: const Duration(seconds: 3),
      )) {
        if (!services.contains(ptr.domainName)) services.add(ptr.domainName);
      }

      for (final service in services) {
        await for (final srv in client.lookup<SrvResourceRecord>(
          ResourceRecordQuery.service(service),
          timeout: const Duration(seconds: 2),
        )) {
          await for (final address in client.lookup<IPAddressResourceRecord>(
            ResourceRecordQuery.addressIPv4(srv.target),
            timeout: const Duration(seconds: 2),
          )) {
            _track(
              name: _instanceLabel(service),
              host: address.address.address,
              port: srv.port,
            );
          }
        }
      }
    } catch (_) {
      // Best effort: drop the client so the next attempt starts clean.
      try {
        _client?.stop();
      } catch (_) {}
      _client = null;
    } finally {
      _discovering = false;
    }
  }

  /// Forgets peers that have stopped announcing.
  void removeStalePeers() {
    if (_registry.prune(DateTime.now())) _emit();
  }

  void _track({required String name, required String host, required int port}) {
    final peer = DiscoveredPeer(
      name: name,
      host: host,
      port: port,
      url: 'http://$host:$port',
    );
    if (_registry.record(peer, DateTime.now())) _emit();
  }

  String _instanceLabel(String service) {
    final suffix = '.$libreshareServiceType';
    if (service.toLowerCase().endsWith(suffix.toLowerCase())) {
      return service.substring(0, service.length - suffix.length);
    }
    return service;
  }

  void _emit() {
    if (_disposed || _peersController.isClosed) return;
    _peersController.add(_registry.peers);
  }

  Future<void> stop() async {
    await _advertiser?.stop();
    _advertiser = null;
    _registry
      ..selfHost = null
      ..selfPort = null;
    try {
      _client?.stop();
    } catch (_) {}
    _client = null;
    if (!_registry.isEmpty) {
      _registry.clear();
      _emit();
    }
  }

  void dispose() {
    _disposed = true;
    unawaited(stop());
    if (!_peersController.isClosed) _peersController.close();
  }
}
