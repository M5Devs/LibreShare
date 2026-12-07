import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

/// One file to place inside a streamed ZIP archive.
class ZipStreamEntry {
  const ZipStreamEntry({required this.name, required this.file});

  /// Name the entry gets inside the archive (already de-duplicated).
  final String name;
  final File file;
}

/// Archives larger than this cannot be addressed with 32-bit ZIP offsets.
const int zip32Limit = 0xFFFFFFFF - (1 << 20);

/// Streams a ZIP archive of [entries] without staging it on disk.
///
/// Every entry is stored uncompressed — the payload is media that is already
/// compressed — and its size is recorded in a trailing data descriptor, so a
/// multi-gigabyte file is read and forwarded in chunks instead of being held in
/// memory or copied to a temp file first. The trade-off is that the response
/// has no `content-length`; clients see a chunked download.
///
/// Entries whose file vanished are skipped. Callers must keep the total under
/// [zip32Limit].
Stream<List<int>> streamZip(Iterable<ZipStreamEntry> entries) async* {
  final directory = <_CentralRecord>[];
  var offset = 0;

  for (final entry in entries) {
    if (!await entry.file.exists()) continue;

    final DateTime modified;
    try {
      modified = (await entry.file.stat()).modified;
    } catch (_) {
      continue;
    }

    final nameBytes = utf8.encode(entry.name);
    final localOffset = offset;
    final time = _dosTime(modified);
    final date = _dosDate(modified);

    final header = _localFileHeader(nameBytes, time, date);
    yield header;
    offset += header.length;

    var crc = 0;
    var size = 0;
    await for (final chunk in entry.file.openRead()) {
      crc = _crc32(chunk, crc);
      size += chunk.length;
      yield chunk;
    }
    offset += size;

    final descriptor = _dataDescriptor(crc, size);
    yield descriptor;
    offset += descriptor.length;

    directory.add(_CentralRecord(
      nameBytes: nameBytes,
      crc: crc,
      size: size,
      localOffset: localOffset,
      time: time,
      date: date,
    ));
  }

  final centralBuilder = BytesBuilder(copy: false);
  for (final record in directory) {
    centralBuilder.add(record.toBytes());
  }
  final central = centralBuilder.takeBytes();
  yield central;

  yield _endOfCentralDirectory(
    entryCount: directory.length,
    centralSize: central.length,
    centralOffset: offset,
  );
}

class _CentralRecord {
  const _CentralRecord({
    required this.nameBytes,
    required this.crc,
    required this.size,
    required this.localOffset,
    required this.time,
    required this.date,
  });

  final List<int> nameBytes;
  final int crc;
  final int size;
  final int localOffset;
  final int time;
  final int date;

  List<int> toBytes() {
    final builder = BytesBuilder(copy: false);
    _writeUint32(builder, 0x02014b50); // central directory header
    _writeUint16(builder, 20); // version made by
    _writeUint16(builder, 20); // version needed
    _writeUint16(builder, 0x0808); // data descriptor + UTF-8 names
    _writeUint16(builder, 0); // store
    _writeUint16(builder, time);
    _writeUint16(builder, date);
    _writeUint32(builder, crc);
    _writeUint32(builder, size); // compressed == stored size
    _writeUint32(builder, size);
    _writeUint16(builder, nameBytes.length);
    _writeUint16(builder, 0); // extra
    _writeUint16(builder, 0); // comment
    _writeUint16(builder, 0); // disk number
    _writeUint16(builder, 0); // internal attributes
    _writeUint32(builder, 0); // external attributes
    _writeUint32(builder, localOffset);
    builder.add(nameBytes);
    return builder.takeBytes();
  }
}

List<int> _localFileHeader(List<int> nameBytes, int time, int date) {
  final builder = BytesBuilder(copy: false);
  _writeUint32(builder, 0x04034b50); // local file header
  _writeUint16(builder, 20); // version needed
  _writeUint16(builder, 0x0808); // data descriptor + UTF-8 names
  _writeUint16(builder, 0); // store
  _writeUint16(builder, time);
  _writeUint16(builder, date);
  _writeUint32(builder, 0); // crc follows the data
  _writeUint32(builder, 0); // sizes follow the data
  _writeUint32(builder, 0);
  _writeUint16(builder, nameBytes.length);
  _writeUint16(builder, 0); // extra
  builder.add(nameBytes);
  return builder.takeBytes();
}

List<int> _dataDescriptor(int crc, int size) {
  final builder = BytesBuilder(copy: false);
  _writeUint32(builder, 0x08074b50); // data descriptor signature
  _writeUint32(builder, crc);
  _writeUint32(builder, size);
  _writeUint32(builder, size);
  return builder.takeBytes();
}

List<int> _endOfCentralDirectory({
  required int entryCount,
  required int centralSize,
  required int centralOffset,
}) {
  final builder = BytesBuilder(copy: false);
  _writeUint32(builder, 0x06054b50); // end of central directory
  _writeUint16(builder, 0); // this disk
  _writeUint16(builder, 0); // disk with the central directory
  _writeUint16(builder, entryCount);
  _writeUint16(builder, entryCount);
  _writeUint32(builder, centralSize);
  _writeUint32(builder, centralOffset);
  _writeUint16(builder, 0); // comment length
  return builder.takeBytes();
}

void _writeUint16(BytesBuilder builder, int value) {
  final data = ByteData(2)..setUint16(0, value, Endian.little);
  builder.add(data.buffer.asUint8List());
}

void _writeUint32(BytesBuilder builder, int value) {
  final data = ByteData(4)..setUint32(0, value, Endian.little);
  builder.add(data.buffer.asUint8List());
}

int _dosTime(DateTime time) =>
    (time.hour << 11) | (time.minute << 5) | (time.second ~/ 2);

int _dosDate(DateTime time) {
  final year = time.year < 1980 ? 1980 : time.year;
  return ((year - 1980) << 9) | (time.month << 5) | time.day;
}

final List<int> _crcTable = _buildCrcTable();

List<int> _buildCrcTable() {
  final table = List<int>.filled(256, 0);
  for (var i = 0; i < 256; i++) {
    var value = i;
    for (var bit = 0; bit < 8; bit++) {
      value = (value & 1) != 0 ? 0xEDB88320 ^ (value >> 1) : value >> 1;
    }
    table[i] = value;
  }
  return table;
}

/// Running CRC-32 of [bytes] appended to the data summarised by [crc].
int _crc32(List<int> bytes, int crc) {
  var value = crc ^ 0xFFFFFFFF;
  for (var i = 0; i < bytes.length; i++) {
    value = _crcTable[(value ^ bytes[i]) & 0xFF] ^ (value >> 8);
  }
  return (value ^ 0xFFFFFFFF) & 0xFFFFFFFF;
}
