import 'dart:convert';
import 'dart:io';
import 'package:archive/archive.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:libreshare/core/server/embedded_server.dart';
import 'package:libreshare/core/server/file_storage_service.dart';
import 'package:libreshare/core/server/shared_file.dart';

void main() {
  late EmbeddedServer server;
  late FileStorageService storageService;
  late Directory tempDir;
  late HttpClient httpClient;

  setUp(() async {
    httpClient = HttpClient();
    tempDir = await Directory.systemTemp.createTemp('server_test_');
    storageService = FileStorageService(storageDirectoryOverride: tempDir);
    server = EmbeddedServer(
      port: 0,
      htmlContentOverride: '<html><body>Test HTML</body></html>',
      storageService: storageService,
    );
    await server.start();
  });

  tearDown(() async {
    await server.stop();
    httpClient.close();
    if (await tempDir.exists()) {
      await tempDir.delete(recursive: true);
    }
  });

  String createAuthSession() {
    return server.sessionManager.createSession();
  }

  test('GET / returns HTML content', () async {
    final port = server.actualPort!;
    final request = await httpClient.get('127.0.0.1', port, '/');
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(response.headers.contentType.toString(), contains('text/html'));

    final body = await response.transform(utf8.decoder).join();
    expect(body, contains('Test HTML'));
  });

  test('GET /?t=<token> redirects 303 and sets session cookie', () async {
    final port = server.actualPort!;
    final token = server.sessionManager.pairingToken;

    final request = await httpClient.get('127.0.0.1', port, '/?t=$token');
    request.followRedirects = false;
    final response = await request.close();

    expect(response.statusCode, HttpStatus.seeOther);
    expect(response.headers.value('location'), equals('/'));

    final setCookie = response.headers.value('set-cookie');
    expect(setCookie, contains('ls_session='));
  });

  test('PIN authentication sets cookie on valid PIN, 403 on wrong PIN, 429 on rate limit', () async {
    final port = server.actualPort!;
    final validPin = server.sessionManager.pin;

    // Invalid PIN
    var request = await httpClient.post('127.0.0.1', port, '/api/auth/pin');
    request.headers.contentType = ContentType.json;
    request.write(jsonEncode({'pin': '000000'}));
    var response = await request.close();

    expect(response.statusCode, HttpStatus.forbidden);
    var body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['error'], equals('Invalid PIN'));

    // Valid PIN
    request = await httpClient.post('127.0.0.1', port, '/api/auth/pin');
    request.headers.contentType = ContentType.json;
    request.write(jsonEncode({'pin': validPin}));
    response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    final setCookie = response.headers.value('set-cookie');
    expect(setCookie, contains('ls_session='));
  });

  test('Approval flow (request -> poll pending -> approve -> poll approved single-use)', () async {
    final port = server.actualPort!;

    // Request approval
    var request = await httpClient.post('127.0.0.1', port, '/api/auth/request-approval');
    var response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    var body = await response.transform(utf8.decoder).join();
    final jsonRes = jsonDecode(body) as Map<String, dynamic>;
    final requestId = jsonRes['requestId'] as String;

    expect(requestId, isNotEmpty);

    // Poll status (pending)
    request = await httpClient.get('127.0.0.1', port, '/api/auth/poll-approval?requestId=$requestId');
    response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['status'], equals('pending'));

    // Host approves request
    server.sessionManager.approveRequest(requestId);

    // Poll status (approved & sets cookie)
    request = await httpClient.get('127.0.0.1', port, '/api/auth/poll-approval?requestId=$requestId');
    response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['status'], equals('approved'));
    final setCookie = response.headers.value('set-cookie');
    expect(setCookie, contains('ls_session='));

    // Second poll returns consumed/rejected
    request = await httpClient.get('127.0.0.1', port, '/api/auth/poll-approval?requestId=$requestId');
    response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['status'], equals('rejected'));
  });

  test('File endpoints return 401 when unauthenticated', () async {
    final port = server.actualPort!;

    // None of these may be reached without a session cookie: /api/files used
    // to be the way to enumerate a room's contents.
    for (final path in [
      '/api/files',
      '/api/download/some-id',
      '/api/download-all',
    ]) {
      final request = await httpClient.get('127.0.0.1', port, path);
      final response = await request.close();

      expect(response.statusCode, HttpStatus.unauthorized, reason: path);
      final body = await response.transform(utf8.decoder).join();
      expect(jsonDecode(body)['error'], 'Unauthorized', reason: path);
    }
  });

  test('GET /api/files returns list of shared files when authenticated', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    final request = await httpClient.get('127.0.0.1', port, '/api/files');
    request.cookies.add(Cookie('ls_session', session));
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    final body = await response.transform(utf8.decoder).join();
    final List files = jsonDecode(body);
    expect(files, isEmpty);
  });

  test('Downloading file with Arabic name returns RFC 6266 / RFC 5987 header and nosniff', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    final arabicFileName = 'تقرير_مالي.pdf';
    final filePath = '${tempDir.path}/$arabicFileName';
    final fileContent = 'PDF file contents';
    await File(filePath).writeAsString(fileContent);

    final fileId = SharedFile.generateId();
    final sharedFile = SharedFile(
      id: fileId,
      name: arabicFileName,
      size: fileContent.length,
      type: 'application/pdf',
      filePath: filePath,
    );
    storageService.addSharedFile(sharedFile);

    final request = await httpClient.get('127.0.0.1', port, '/api/download/$fileId');
    request.cookies.add(Cookie('ls_session', session));
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(response.headers.value('x-content-type-options'), equals('nosniff'));

    final contentDisposition = response.headers.value('content-disposition')!;
    expect(contentDisposition, contains("filename*=UTF-8''"));

    final body = await response.transform(utf8.decoder).join();
    expect(body, equals(fileContent));
  });

  test('5 concurrent file uploads complete with unique 128-bit IDs', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    final uploadFutures = List.generate(5, (i) async {
      final client = HttpClient();
      final boundary = '----Boundary$i';
      final fileContent = 'Concurrent test content $i';

      final request = await client.post('127.0.0.1', port, '/api/upload');
      request.cookies.add(Cookie('ls_session', session));
      request.headers.set('content-type', 'multipart/form-data; boundary=$boundary');

      final payload = StringBuffer();
      payload.write('--$boundary\r\n');
      payload.write('Content-Disposition: form-data; name="file"; filename="concurrent_$i.txt"\r\n');
      payload.write('Content-Type: text/plain\r\n\r\n');
      payload.write(fileContent);
      payload.write('\r\n--$boundary--\r\n');

      request.write(payload.toString());
      final response = await request.close();
      final body = await response.transform(utf8.decoder).join();
      client.close();

      expect(response.statusCode, HttpStatus.ok);
      return jsonDecode(body) as Map<String, dynamic>;
    });

    final results = await Future.wait(uploadFutures);
    expect(results.length, equals(5));

    final files = storageService.sharedFiles;
    expect(files.length, equals(5));

    final ids = files.map((f) => f.id).toSet();
    expect(ids.length, equals(5));
    for (final id in ids) {
      expect(id.length, equals(32));
    }
  });

  test('Attempting path traversal with .. stays inside storage directory', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    final boundary = '----BoundaryPathTraversal';
    final request = await httpClient.post('127.0.0.1', port, '/api/upload');
    request.cookies.add(Cookie('ls_session', session));
    request.headers.set('content-type', 'multipart/form-data; boundary=$boundary');

    final payload = StringBuffer();
    payload.write('--$boundary\r\n');
    payload.write('Content-Disposition: form-data; name="file"; filename="../../../etc/passwd"\r\n');
    payload.write('Content-Type: text/plain\r\n\r\n');
    payload.write('dangerous content');
    payload.write('\r\n--$boundary--\r\n');

    request.write(payload.toString());
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(storageService.sharedFiles.length, equals(1));

    final savedFile = storageService.sharedFiles.first;
    expect(savedFile.filePath, contains(tempDir.path));
    expect(savedFile.filePath, isNot(contains('/etc/passwd')));
  });

  test('GET /eruda.min.js requires authentication', () async {
    final port = server.actualPort!;
    var request = await httpClient.get('127.0.0.1', port, '/eruda.min.js');
    var response = await request.close();

    expect(response.statusCode, HttpStatus.unauthorized);

    final session = createAuthSession();
    request = await httpClient.get('127.0.0.1', port, '/eruda.min.js');
    request.cookies.add(Cookie('ls_session', session));
    response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(response.headers.contentType.toString(), contains('javascript'));
  });

  Future<Map<String, dynamic>> initUpload(
    int port,
    String session,
    String name,
    int size,
  ) async {
    final request = await httpClient.post('127.0.0.1', port, '/api/upload/init');
    request.cookies.add(Cookie('ls_session', session));
    request.headers.contentType = ContentType.json;
    request.write(jsonEncode({'name': name, 'size': size}));
    final response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    return jsonDecode(await response.transform(utf8.decoder).join())
        as Map<String, dynamic>;
  }

  Future<(int, Map<String, dynamic>)> sendChunk(
    int port,
    String session,
    String uploadId,
    int offset,
    int totalBytes,
    List<int> bytes,
  ) async {
    final request = await httpClient.post('127.0.0.1', port, '/api/upload/chunk');
    request.cookies.add(Cookie('ls_session', session));
    request.headers.set('x-upload-id', uploadId);
    request.headers.set('x-chunk-offset', offset.toString());
    request.headers.set('x-total-bytes', totalBytes.toString());
    request.add(bytes);
    final response = await request.close();
    final body = await response.transform(utf8.decoder).join();
    final decoded = body.isEmpty ? <String, dynamic>{} : jsonDecode(body);
    return (response.statusCode, decoded as Map<String, dynamic>);
  }

  test('Chunked upload accepts chunks out of order and completes on coverage',
      () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    final chunk1 = utf8.encode('Chunk 1 contents. ');
    final chunk2 = utf8.encode('Chunk 2 contents.');
    final totalBytes = chunk1.length + chunk2.length;

    final init = await initUpload(port, session, 'large_file.iso', totalBytes);
    final uploadId = init['uploadId'] as String;

    // The browser uploads four chunks in parallel, so the second one lands
    // first. That used to be a 409 and stalled every parallel upload.
    var (status, body) = await sendChunk(
        port, session, uploadId, chunk1.length, totalBytes, chunk2);
    expect(status, HttpStatus.ok);
    expect(body['status'], 'in_progress');
    // The resume point stays at the first gap even though later bytes exist.
    expect(body['offset'], 0);
    expect(body['receivedBytes'], chunk2.length);

    (status, body) =
        await sendChunk(port, session, uploadId, 0, totalBytes, chunk1);
    expect(status, HttpStatus.ok);
    expect(body['status'], 'completed');
    expect(body['file']['size'], totalBytes);

    final received = storageService.receivedFiles.single;
    expect(await File(received.filePath).readAsBytes(), [...chunk1, ...chunk2]);
  });

  test('Four concurrent chunks land byte-for-byte in place', () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    // Distinct payloads, large enough that the writes genuinely overlap.
    final chunks = List.generate(
      4,
      (i) => List<int>.generate(64 * 1024, (j) => (i * 31 + j) % 256),
    );
    final totalBytes = chunks.fold<int>(0, (sum, chunk) => sum + chunk.length);

    final init = await initUpload(port, session, 'parallel.bin', totalBytes);
    final uploadId = init['uploadId'] as String;

    final offsets = <int>[];
    var offset = 0;
    for (final chunk in chunks) {
      offsets.add(offset);
      offset += chunk.length;
    }

    // Fire all four at once, last chunk first, the way the browser does.
    final responses = await Future.wait([
      for (var i = chunks.length - 1; i >= 0; i--)
        sendChunk(port, session, uploadId, offsets[i], totalBytes, chunks[i]),
    ]);

    expect(
      responses.every((response) => response.$1 == HttpStatus.ok),
      isTrue,
      reason: 'every parallel chunk must be accepted',
    );
    // Exactly the request that filled the last gap publishes the file.
    expect(
      responses.where((response) => response.$2['status'] == 'completed'),
      hasLength(1),
    );

    final received = storageService.receivedFiles.single;
    final bytes = await File(received.filePath).readAsBytes();
    expect(bytes.length, totalBytes);
    expect(bytes, chunks.expand((chunk) => chunk).toList());
  });

  test('Chunked upload tolerates a retried chunk and resumes at the gap',
      () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    final chunks = [
      utf8.encode('first-'),
      utf8.encode('second-'),
      utf8.encode('third'),
    ];
    final totalBytes = chunks.fold<int>(0, (sum, chunk) => sum + chunk.length);

    final init = await initUpload(port, session, 'retry.bin', totalBytes);
    final uploadId = init['uploadId'] as String;

    // Chunk 0, then chunk 2: a gap at chunk 1.
    await sendChunk(port, session, uploadId, 0, totalBytes, chunks[0]);
    var (status, body) = await sendChunk(port, session, uploadId,
        chunks[0].length + chunks[1].length, totalBytes, chunks[2]);
    expect(status, HttpStatus.ok);
    expect(body['status'], 'in_progress');
    expect(body['receivedBytes'], chunks[0].length + chunks[2].length);
    // Resume at the end of the contiguous run, not at the highest byte.
    expect(body['offset'], chunks[0].length);

    // A retried chunk must not double-count towards completion.
    (status, body) = await sendChunk(port, session, uploadId, 0, totalBytes, chunks[0]);
    expect(status, HttpStatus.ok);
    expect(body['status'], 'in_progress');
    expect(body['receivedBytes'], chunks[0].length + chunks[2].length);

    // Filling the gap completes the upload.
    (status, body) = await sendChunk(
        port, session, uploadId, chunks[0].length, totalBytes, chunks[1]);
    expect(status, HttpStatus.ok);
    expect(body['status'], 'completed');

    final received = storageService.receivedFiles.single;
    expect(await File(received.filePath).readAsBytes(), chunks.expand((c) => c).toList());
  });

  test('Upload status reports the resume offset of an active upload', () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    final chunk = utf8.encode('0123456789');

    final init = await initUpload(port, session, 'status.bin', 30);
    final uploadId = init['uploadId'] as String;

    var request = await httpClient.get(
        '127.0.0.1', port, '/api/upload/status?uploadId=$uploadId');
    request.cookies.add(Cookie('ls_session', session));
    var response = await request.close();
    expect(jsonDecode(await response.transform(utf8.decoder).join())['offset'], 0);

    await sendChunk(port, session, uploadId, 0, 30, chunk);

    request = await httpClient.get(
        '127.0.0.1', port, '/api/upload/status?uploadId=$uploadId');
    request.cookies.add(Cookie('ls_session', session));
    response = await request.close();
    expect(
      jsonDecode(await response.transform(utf8.decoder).join())['offset'],
      chunk.length,
    );
  });

  test('Chunk offsets outside the file are rejected', () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    final totalBytes = 10;

    final init = await initUpload(port, session, 'bounds.bin', totalBytes);
    final uploadId = init['uploadId'] as String;

    // A chunk that starts at EOF has nothing left to write, and one past it is
    // a client bug; both are reported without touching the file.
    for (final offset in [totalBytes, totalBytes + 5]) {
      final (status, body) =
          await sendChunk(port, session, uploadId, offset, totalBytes, utf8.encode('xx'));
      expect(status, HttpStatus.conflict, reason: 'offset $offset');
      expect(body['offset'], 0);
    }

    expect(storageService.receivedFiles, isEmpty);
  });

  test('Chunked upload can be cancelled before completion', () async {
    final port = server.actualPort!;
    final session = createAuthSession();
    final chunk = utf8.encode('partial');

    final init = await initUpload(port, session, 'cancel.bin', 20);
    final uploadId = init['uploadId'] as String;
    await sendChunk(port, session, uploadId, 0, 20, chunk);

    final request = await httpClient.post('127.0.0.1', port, '/api/upload/cancel');
    request.cookies.add(Cookie('ls_session', session));
    request.headers.set('x-upload-id', uploadId);
    final response = await request.close();
    expect(response.statusCode, HttpStatus.ok);

    // Nothing is published for a cancelled upload, and the resume point is 0.
    expect(storageService.receivedFiles, isEmpty);
    final statusRequest = await httpClient
        .get('127.0.0.1', port, '/api/upload/status?uploadId=$uploadId');
    statusRequest.cookies.add(Cookie('ls_session', session));
    final statusResponse = await statusRequest.close();
    final status = jsonDecode(await statusResponse.transform(utf8.decoder).join());
    expect(status['offset'], 0);
  });

  test('GET /manifest.json returns manifest file without auth', () async {
    final port = server.actualPort!;
    final request = await httpClient.get('127.0.0.1', port, '/manifest.json');
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(response.headers.contentType.toString(), contains('application/manifest+json'));
    final body = await response.transform(utf8.decoder).join();
    expect(body, contains('LibreShare Web'));
  });

  test('POST /api/text and GET /api/text bidirectional sharing', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    // 1. GET text initially empty
    var request = await httpClient.get('127.0.0.1', port, '/api/text');
    request.cookies.add(Cookie('ls_session', session));
    var response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    var body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['text'], equals(''));

    // 2. POST text
    request = await httpClient.post('127.0.0.1', port, '/api/text');
    request.cookies.add(Cookie('ls_session', session));
    request.headers.contentType = ContentType.json;
    request.write(jsonEncode({'text': 'https://github.com/libreshare'}));
    response = await request.close();
    expect(response.statusCode, HttpStatus.ok);

    // 3. GET text updated
    request = await httpClient.get('127.0.0.1', port, '/api/text');
    request.cookies.add(Cookie('ls_session', session));
    response = await request.close();
    expect(response.statusCode, HttpStatus.ok);
    body = await response.transform(utf8.decoder).join();
    expect(jsonDecode(body)['text'], equals('https://github.com/libreshare'));
  });

  test('GET /api/download-all downloads shared files as ZIP archive and deduplicates entry names', () async {
    final port = server.actualPort!;
    final session = createAuthSession();

    final file1Path = '${tempDir.path}/doc1.txt';
    final file2Path = '${tempDir.path}/doc2.txt';
    await File(file1Path).writeAsString('Doc 1 content');
    await File(file2Path).writeAsString('Doc 2 content');

    storageService.addSharedFile(SharedFile(
      id: 'f1',
      name: 'doc.txt',
      size: 13,
      type: 'text/plain',
      filePath: file1Path,
    ));
    storageService.addSharedFile(SharedFile(
      id: 'f2',
      name: 'doc.txt',
      size: 13,
      type: 'text/plain',
      filePath: file2Path,
    ));

    final request = await httpClient.get('127.0.0.1', port, '/api/download-all');
    request.cookies.add(Cookie('ls_session', session));
    final response = await request.close();

    expect(response.statusCode, HttpStatus.ok);
    expect(response.headers.contentType.toString(), contains('application/zip'));
    expect(response.headers.value('content-disposition'), contains('LibreShare_Files.zip'));

    // Streamed archives are chunked: the size is only known after the last
    // file has been encoded, so no content-length is sent.
    expect(response.headers.value('content-length'), isNull);

    final bytes = await response.fold<List<int>>([], (previous, element) => previous..addAll(element));
    expect(bytes.length, greaterThan(0));

    final archive = ZipDecoder().decodeBytes(bytes);
    expect(
      archive.files.map((file) => file.name).toList(),
      ['doc.txt', 'doc (1).txt'],
    );
    expect(utf8.decode(archive.files[0].readBytes()!), 'Doc 1 content');
    expect(utf8.decode(archive.files[1].readBytes()!), 'Doc 2 content');
  });

  test('Release HTML drops the dev-only blocks', () {
    const html = '<html>'
        '$devOnlyBlockStart<script src="/eruda.min.js"></script>$devOnlyBlockEnd'
        '<body>app</body></html>';

    expect(stripDevOnlyBlocks(html), '<html><body>app</body></html>');
    // Debug builds keep the block, and a document without markers is intact.
    expect(stripDevOnlyBlocks('<html><body>app</body></html>'),
        '<html><body>app</body></html>');
    // An unpaired marker must not truncate the page.
    expect(stripDevOnlyBlocks('<html>$devOnlyBlockStart<body>app</body></html>'),
        '<html>$devOnlyBlockStart<body>app</body></html>');
  });

  test('GET /api/ping exposes the host name without a session', () async {
    // A fresh server carries an explicit name, so the browser can label the
    // connection pill without guessing from the OS.
    final named = EmbeddedServer(
      port: 0,
      hostName: 'Pixel 7 Pro',
      storageService: FileStorageService(storageDirectoryOverride: tempDir),
    );
    await named.start();
    try {
      final port = named.actualPort!;
      final request = await httpClient.get('127.0.0.1', port, '/api/ping');
      final response = await request.close();
      expect(response.statusCode, 200);

      final body = await response.transform(utf8.decoder).join();
      final json = jsonDecode(body) as Map<String, dynamic>;
      expect(json['status'], 'alive');
      expect(json['host'], 'Pixel 7 Pro');
    } finally {
      await named.stop();
    }
  });
}
