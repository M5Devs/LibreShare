import 'dart:io';

import 'package:flutter/services.dart';

/// Holds Android's `WifiManager.MulticastLock` while a room is open.
///
/// Android filters inbound multicast packets unless this lock is held, so mDNS
/// responses never reach the socket and discovery silently finds nothing. On
/// every other platform this is a no-op.
class MulticastLock {
  static const _channel = MethodChannel('com.m5dev.libreshare/multicast');

  static bool _held = false;

  /// Takes the lock. Safe to call repeatedly; the second call does nothing.
  static Future<void> acquire() async {
    if (!Platform.isAndroid || _held) return;
    try {
      await _channel.invokeMethod<void>('acquire');
      _held = true;
    } catch (_) {
      // Best effort: discovery may find nothing, but the app must not crash.
    }
  }

  /// Drops the lock so Android can re-enable its multicast filter.
  static Future<void> release() async {
    if (!Platform.isAndroid || !_held) return;
    try {
      await _channel.invokeMethod<void>('release');
      _held = false;
    } catch (_) {}
  }
}
