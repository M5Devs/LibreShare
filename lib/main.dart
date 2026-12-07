import 'package:flutter/material.dart';

import 'app_routes.dart';
import 'core/utils/permission_helper.dart';
import 'state/share_controller.dart';
import 'state/share_scope.dart';
import 'theme/app_theme.dart';

void main() {
  runApp(const LibreShareApp());
}

class LibreShareApp extends StatefulWidget {
  const LibreShareApp({super.key, this.controllerOverride});

  /// Injected by tests to avoid touching real platform services.
  final ShareController? controllerOverride;

  @override
  State<LibreShareApp> createState() => _LibreShareAppState();
}

class _LibreShareAppState extends State<LibreShareApp> {
  /// Lets non-widget code (the permission warm-up) reach a live context.
  static final GlobalKey<NavigatorState> navigatorKey =
      GlobalKey<NavigatorState>();

  late final ShareController _controller;

  @override
  void initState() {
    super.initState();
    _controller = widget.controllerOverride ?? ShareController();
    _controller.init();

    // Ask for everything up front, on the first frame, so the prompts appear
    // before the user starts a transfer instead of interrupting one.
    if (widget.controllerOverride == null) {
      WidgetsBinding.instance.addPostFrameCallback((_) => _warmUpPermissions());
    }
  }

  Future<void> _warmUpPermissions() async {
    final ctx = navigatorKey.currentContext;
    if (ctx == null || !ctx.mounted) return;

    await PermissionHelper.requestStoragePermissions(ctx);
    if (!ctx.mounted) return;
    await PermissionHelper.requestMediaPermissions(ctx);
    if (!ctx.mounted) return;
    await PermissionHelper.requestNotificationPermission(ctx);
    if (!ctx.mounted) return;
    await PermissionHelper.requestFullStoragePermission(ctx);
  }

  @override
  void dispose() {
    if (widget.controllerOverride == null) {
      _controller.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ShareScope(
      controller: _controller,
      child: MaterialApp(
        navigatorKey: navigatorKey,
        title: 'LibreShare',
        debugShowCheckedModeBanner: false,
        theme: AppTheme.dark(),
        initialRoute: AppRoutes.splash,
        // The default generator would build '/' below '/splash', so the radar
        // would start behind the splash and the hand-off would stack a second
        // home screen. Start with exactly one route instead.
        onGenerateInitialRoutes: (initial) => [
          MaterialPageRoute<void>(
            settings: RouteSettings(name: initial),
            builder: AppRoutes.map()[initial]!,
          ),
        ],
        routes: AppRoutes.map(),
      ),
    );
  }
}
