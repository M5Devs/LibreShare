import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:libreshare/core/network/mdns_advertiser.dart';
import 'package:libreshare/core/network/mdns_discovery.dart';
import 'package:libreshare/core/network/multicast_lock.dart';

Uint8List _query(List<String> names) {
  final builder = BytesBuilder();
  builder.add([0x12, 0x34, 0x00, 0x00, 0x00, names.length, 0, 0, 0, 0, 0, 0]);
  for (final name in names) {
    builder.add(encodeDnsName(name));
    builder.add([0x00, 0x0c, 0x00, 0x01]); // PTR, IN
  }
  return builder.takeBytes();
}

bool _contains(Uint8List haystack, List<int> needle) {
  for (var i = 0; i + needle.length <= haystack.length; i++) {
    var match = true;
    for (var j = 0; j < needle.length; j++) {
      if (haystack[i + j] != needle[j]) {
        match = false;
        break;
      }
    }
    if (match) return true;
  }
  return false;
}

void main() {
  group('DNS name encoding', () {
    test('encodes one length-prefixed label per dot-separated part', () {
      expect(
        encodeDnsName('_libreshare._tcp.local'),
        [
          11, ...utf8.encode('_libreshare'),
          4, ...utf8.encode('_tcp'),
          5, ...utf8.encode('local'),
          0,
        ],
      );
    });

    test('skips empty labels and terminates with a zero byte', () {
      expect(encodeDnsName('a..b'), [1, 0x61, 1, 0x62, 0]);
      expect(encodeDnsName(''), [0]);
    });
  });

  group('announcement packet', () {
    final packet = buildAnnouncement(
      instanceName: 'Pixel 7.$libreshareServiceType',
      hostName: 'libreshare-pixel-7.local',
      port: 5000,
      address: '192.168.1.7',
    );

    test('is an authoritative response with four answers', () {
      expect(packet.sublist(0, 2), [0, 0]); // transaction id
      expect(packet[2], 0x84); // response + authoritative
      expect(packet[4], 0); // no questions
      expect(packet[5], 0);
      expect(packet[6], 0);
      expect(packet[7], 4); // four answers
      expect(packet.sublist(8, 12), [0, 0, 0, 0]); // no authority/additional
    });

    test('carries the service type, instance, host, port and address', () {
      expect(_contains(packet, encodeDnsName(libreshareServiceType)), isTrue);
      expect(
        _contains(packet, encodeDnsName('Pixel 7.$libreshareServiceType')),
        isTrue,
      );
      expect(_contains(packet, encodeDnsName('libreshare-pixel-7.local')), isTrue);
      expect(_contains(packet, [0x13, 0x88]), isTrue); // 5000, big endian
      expect(_contains(packet, [192, 168, 1, 7]), isTrue);
    });

    test('is not mistaken for a query', () {
      expect(parseQuestionNames(packet), isEmpty);
    });
  });

  group('question parsing', () {
    test('reads every question name', () {
      expect(
        parseQuestionNames(_query([libreshareServiceType, '_http._tcp.local'])),
        [libreshareServiceType, '_http._tcp.local'],
      );
    });

    test('follows compression pointers', () {
      final builder = BytesBuilder();
      builder.add([0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0]);
      builder.add(encodeDnsName(libreshareServiceType));
      builder.add([0x00, 0x0c, 0x00, 0x01]);
      // Second question reuses the name at offset 12.
      builder.add([0xC0, 0x0C, 0x00, 0x0c, 0x00, 0x01]);

      expect(
        parseQuestionNames(builder.takeBytes()),
        [libreshareServiceType, libreshareServiceType],
      );
    });

    test('ignores malformed and truncated packets', () {
      expect(parseQuestionNames(Uint8List.fromList([1, 2, 3])), isEmpty);
      expect(
        parseQuestionNames(Uint8List.fromList([0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 9])),
        isEmpty,
      );
    });
  });

  group('host labels', () {
    test('turn a device name into a legal DNS label', () {
      expect(sanitizeHostLabel('Pixel 7'), 'libreshare-pixel-7');
      expect(sanitizeHostLabel('محمد'), 'libreshare-device');
      expect(sanitizeHostLabel('  --a--b--  '), 'libreshare-a-b');
      expect(sanitizeHostLabel(''), 'libreshare-device');
      expect(sanitizeHostLabel(List.filled(80, 'x').join()).length, 40 + 'libreshare-'.length);
    });
  });

  group('peer registry', () {
    const peer = DiscoveredPeer(
      name: 'Pixel 7',
      host: '192.168.1.7',
      port: 5000,
      url: 'http://192.168.1.7:5000',
    );

    test('records a peer once per address', () {
      final registry = PeerRegistry();
      final now = DateTime(2026, 1, 1, 12);

      expect(registry.record(peer, now), isTrue);
      expect(registry.record(peer, now), isFalse);
      expect(registry.peers, [peer]);
    });

    test('reports a change when the name of a known peer changes', () {
      final registry = PeerRegistry();
      final now = DateTime(2026, 1, 1, 12);
      registry.record(peer, now);

      const renamed = DiscoveredPeer(
        name: 'Pixel 7 Pro',
        host: '192.168.1.7',
        port: 5000,
        url: 'http://192.168.1.7:5000',
      );
      expect(registry.record(renamed, now), isTrue);
      expect(registry.peers.single.name, 'Pixel 7 Pro');
    });

    test('ignores this device announcing itself', () {
      final registry = PeerRegistry()
        ..selfHost = '192.168.1.7'
        ..selfPort = 5000;

      expect(registry.record(peer, DateTime(2026, 1, 1)), isFalse);
      expect(registry.peers, isEmpty);

      // The same address on another port is somebody else.
      expect(
        registry.record(
          const DiscoveredPeer(
            name: 'Other',
            host: '192.168.1.7',
            port: 6000,
            url: 'http://192.168.1.7:6000',
          ),
          DateTime(2026, 1, 1),
        ),
        isTrue,
      );
    });

    test('prunes peers that stopped announcing', () {
      final registry = PeerRegistry(timeout: const Duration(seconds: 90));
      final seen = DateTime(2026, 1, 1, 12);
      registry.record(peer, seen);

      expect(registry.prune(seen.add(const Duration(seconds: 89))), isFalse);
      expect(registry.peers, hasLength(1));

      expect(registry.prune(seen.add(const Duration(seconds: 91))), isTrue);
      expect(registry.peers, isEmpty);
    });
  });

  group('multicast lock', () {
    test('never touches the platform channel off Android', () async {
      if (Platform.isAndroid) return; // The lock is real there.
      TestWidgetsFlutterBinding.ensureInitialized();

      final calls = <String>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
        const MethodChannel('com.m5dev.libreshare/multicast'),
        (call) async {
          calls.add(call.method);
          return null;
        },
      );
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(
          const MethodChannel('com.m5dev.libreshare/multicast'),
          null,
        );
      });

      await MulticastLock.acquire();
      await MulticastLock.release();

      expect(calls, isEmpty);
    });
  });
}
