import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../app_routes.dart';
import '../../state/share_controller.dart';
import '../../state/share_scope.dart';
import '../../theme/app_theme.dart';
import '../common/radar_widget.dart';
import '../common/ui_kit.dart';
import '../picker/file_picker_screen.dart';

/// Home hub: a pulsing radar that starts/stops the room, plus the three ways
/// into the app.
class HomeScreen extends StatelessWidget {
  const HomeScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final controller = ShareScope.of(context);

    return Scaffold(
      backgroundColor: AppColors.backgroundDeep,
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        leading: Padding(
          padding: const EdgeInsets.only(left: 16),
          child: Container(
            width: 36,
            height: 36,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: AppColors.primary.withValues(alpha: 0.15),
              border: Border.all(
                color: AppColors.primary.withValues(alpha: 0.4),
              ),
            ),
            child: const Icon(
              Icons.share_rounded,
              size: 18,
              color: AppColors.primary,
            ),
          ),
        ),
        title: const Text(
          'LibreShare',
          style: TextStyle(
            color: AppColors.textPrimary,
            fontWeight: FontWeight.w800,
            fontSize: 18,
            letterSpacing: -0.3,
          ),
        ),
        actions: [
          IconButton(
            icon: const Icon(
              Icons.computer_rounded,
              color: AppColors.textSecondary,
            ),
            onPressed: () => _showConnectSheet(context),
            tooltip: 'Connect to PC / Browser',
          ),
          IconButton(
            icon: const Icon(
              Icons.settings_rounded,
              color: AppColors.textSecondary,
            ),
            // No settings screen yet; land on the file list meanwhile.
            onPressed: () => Navigator.of(context).pushNamed(AppRoutes.files),
            tooltip: 'Settings',
          ),
          const SizedBox(width: 8),
        ],
      ),
      body: _LinkWatcher(
        child: SafeArea(
          child: Column(
            children: [
              const _StatusBar(),
              Expanded(
                child: Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      RadarWidget(
                        isActive: controller.isRunning,
                        onTap: () {
                          if (controller.isRunning) {
                            controller.stop();
                          } else {
                            controller.start();
                          }
                        },
                      ),
                      const SizedBox(height: 16),
                      controller.isRunning
                          ? const StatusPill(
                              label: 'Searching for devices…',
                              icon: Icons.radar_rounded,
                              color: AppColors.accent,
                            )
                          : const Text(
                              'Tap to start sharing',
                              style: TextStyle(
                                color: AppColors.textMuted,
                                fontSize: 13,
                                fontWeight: FontWeight.w500,
                              ),
                            ),
                      if (controller.serverUrl != null) ...[
                        const SizedBox(height: 10),
                        _QrChip(url: controller.serverUrl!),
                      ],
                    ],
                  ),
                ),
              ),
              const _NearbyDevicesList(),
              const _BottomActions(),
              const SizedBox(height: 24),
            ],
          ),
        ),
      ),
    );
  }

  void _showConnectSheet(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (sheetContext) => Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Connect to',
              style: TextStyle(
                color: AppColors.textPrimary,
                fontSize: 18,
                fontWeight: FontWeight.w700,
              ),
            ),
            const SizedBox(height: 20),
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: Container(
                width: 42,
                height: 42,
                decoration: BoxDecoration(
                  color: AppColors.primary.withValues(alpha: 0.15),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: const Icon(Icons.laptop_rounded, color: AppColors.primary),
              ),
              title: const Text(
                'Computer / Browser',
                style: TextStyle(
                  color: AppColors.textPrimary,
                  fontWeight: FontWeight.w600,
                ),
              ),
              subtitle: const Text(
                'Open in Chrome, Safari or Edge',
                style: TextStyle(color: AppColors.textMuted, fontSize: 12),
              ),
              onTap: () {
                Navigator.of(sheetContext).pop();
                Navigator.of(context).pushNamed(AppRoutes.connectPc);
              },
            ),
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: Container(
                width: 42,
                height: 42,
                decoration: BoxDecoration(
                  color: AppColors.accent.withValues(alpha: 0.15),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: const Icon(
                  Icons.phone_android_rounded,
                  color: AppColors.accent,
                ),
              ),
              title: const Text(
                'KaiOS Device',
                style: TextStyle(
                  color: AppColors.textPrimary,
                  fontWeight: FontWeight.w600,
                ),
              ),
              subtitle: const Text(
                'Feature phones with KaiOS',
                style: TextStyle(color: AppColors.textMuted, fontSize: 12),
              ),
              onTap: () {
                Navigator.of(sheetContext).pop();
                Navigator.of(context).pushNamed(AppRoutes.connectKaios);
              },
            ),
            const SizedBox(height: 8),
          ],
        ),
      ),
    );
  }
}

/// Hands off to the transfer room when a peer links while home is on screen.
///
/// Home is otherwise stateless, so without this an inbound connection would
/// stay invisible: the other hand-off points are a scan or an accepted request.
class _LinkWatcher extends StatefulWidget {
  const _LinkWatcher({required this.child});

  final Widget child;

  @override
  State<_LinkWatcher> createState() => _LinkWatcherState();
}

class _LinkWatcherState extends State<_LinkWatcher> {
  ShareController? _controller;
  int _seenEpoch = 0;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final controller = ShareScope.of(context);
    if (_controller == controller) return;

    _controller?.removeListener(_onControllerChanged);
    _controller = controller;
    _seenEpoch = controller.connectionEpoch;
    controller.addListener(_onControllerChanged);
  }

  @override
  void dispose() {
    _controller?.removeListener(_onControllerChanged);
    super.dispose();
  }

  void _onControllerChanged() {
    final controller = _controller;
    if (controller == null || !mounted) return;
    if (controller.connectionEpoch == _seenEpoch) return;

    _seenEpoch = controller.connectionEpoch;
    if (!controller.peerConnected) return;

    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) AppRoutes.openSession(context);
    });
  }

  @override
  Widget build(BuildContext context) => widget.child;
}

class _StatusBar extends StatelessWidget {
  const _StatusBar();

  @override
  Widget build(BuildContext context) {
    final controller = ShareScope.of(context);

    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Expanded(
            child: Row(
              children: [
                const Icon(Icons.wifi_rounded, size: 14, color: AppColors.textMuted),
                const SizedBox(width: 4),
                // Addresses run long on real networks; the pill beside it must
                // never be pushed off screen.
                Flexible(
                  child: Text(
                    controller.serverUrl ?? 'Not connected',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(color: AppColors.textMuted, fontSize: 12),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),
          StatusPill(
            label: controller.isRunning ? 'Online' : 'Offline',
            icon: Icons.circle,
            color: controller.isRunning ? AppColors.success : AppColors.textMuted,
          ),
        ],
      ),
    );
  }
}

class _QrChip extends StatelessWidget {
  const _QrChip({required this.url});

  final String url;

  @override
  Widget build(BuildContext context) {
    return GestureDetector(
      onTap: () => Clipboard.setData(ClipboardData(text: url)),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
        decoration: BoxDecoration(
          color: AppColors.surface,
          borderRadius: BorderRadius.circular(20),
          border: Border.all(color: AppColors.border),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.qr_code_rounded, size: 15, color: AppColors.accent),
            const SizedBox(width: 6),
            Flexible(
              child: Text(
                url,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: AppColors.textSecondary, fontSize: 11.5),
              ),
            ),
            const SizedBox(width: 8),
            const Icon(Icons.copy_rounded, size: 13, color: AppColors.textMuted),
          ],
        ),
      ),
    );
  }
}

class _NearbyDevicesList extends StatelessWidget {
  const _NearbyDevicesList();

  @override
  Widget build(BuildContext context) {
    final controller = ShareScope.of(context);
    final peers = controller.nearbyPeers;
    if (peers.isEmpty) return const SizedBox.shrink();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Padding(
          padding: EdgeInsets.fromLTRB(20, 0, 20, 8),
          child: Text(
            'Nearby devices',
            style: TextStyle(
              color: AppColors.textMuted,
              fontSize: 12,
              fontWeight: FontWeight.w600,
              letterSpacing: 0.5,
            ),
          ),
        ),
        SizedBox(
          height: 76,
          child: ListView.separated(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.symmetric(horizontal: 16),
            itemCount: peers.length,
            separatorBuilder: (_, _) => const SizedBox(width: 10),
            itemBuilder: (context, index) {
              final peer = peers[index];
              return GestureDetector(
                onTap: () async {
                  final connected = await controller.connectToPeer(peer.url);
                  if (connected && context.mounted) {
                    AppRoutes.openSession(context);
                  }
                },
                child: Container(
                  width: 120,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: AppColors.surface,
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(color: AppColors.border),
                  ),
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      const Icon(
                        Icons.smartphone_rounded,
                        color: AppColors.accent,
                        size: 22,
                      ),
                      const SizedBox(height: 6),
                      Text(
                        peer.name,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: AppColors.textPrimary,
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      Text(
                        peer.host,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: AppColors.textMuted,
                          fontSize: 10,
                        ),
                      ),
                    ],
                  ),
                ),
              );
            },
          ),
        ),
        const SizedBox(height: 8),
      ],
    );
  }
}

class _BottomActions extends StatelessWidget {
  const _BottomActions();

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceEvenly,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // Expanded rather than bare children so a 320dp phone cannot push
          // the third action off the edge.
          Expanded(
            child: HeroActionButton(
              emoji: '📤',
              label: 'Send',
              caption: 'Pick files',
              color: AppColors.primary,
              onTap: () => Navigator.of(context).push(
                MaterialPageRoute<void>(builder: (_) => const FilePickerScreen()),
              ),
            ),
          ),
          Expanded(
            child: HeroActionButton(
              emoji: '📥',
              label: 'Receive',
              caption: 'Join a room',
              color: AppColors.accent,
              onTap: () => Navigator.of(context).pushNamed(AppRoutes.receive),
            ),
          ),
          Expanded(
            child: HeroActionButton(
              emoji: '📋',
              label: 'History',
              caption: 'Past transfers',
              color: AppColors.success,
              onTap: () => Navigator.of(context).pushNamed(AppRoutes.files),
            ),
          ),
        ],
      ),
    );
  }
}
