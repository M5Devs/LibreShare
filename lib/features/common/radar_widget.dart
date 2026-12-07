import 'package:flutter/material.dart';

import '../../theme/app_theme.dart';

/// Pulsing radar used as the home screen's primary action.
///
/// The rings animate continuously so the screen looks alive before a room is
/// started; [isActive] marks the state the tap toggles.
class RadarWidget extends StatefulWidget {
  const RadarWidget({super.key, this.onTap, this.isActive = false});

  final VoidCallback? onTap;
  final bool isActive;

  @override
  State<RadarWidget> createState() => _RadarWidgetState();
}

class _RadarWidgetState extends State<RadarWidget>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    duration: const Duration(milliseconds: 2500),
    vsync: this,
  )..repeat();

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 260,
      height: 260,
      child: Stack(
        children: [
          AnimatedBuilder(
            animation: _controller,
            builder: (context, child) => CustomPaint(
              painter: _RadarRingPainter(_controller.value, AppColors.primary),
              size: const Size(260, 260),
            ),
          ),
          Center(
            child: GestureDetector(
              onTap: widget.onTap,
              child: Container(
                width: 86,
                height: 86,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  gradient: const LinearGradient(
                    begin: Alignment.topLeft,
                    end: Alignment.bottomRight,
                    colors: [AppColors.primary, AppColors.accent],
                  ),
                  boxShadow: const [
                    BoxShadow(
                      color: AppColors.glowPrimary,
                      blurRadius: 36,
                      spreadRadius: 6,
                    ),
                    BoxShadow(
                      color: AppColors.glowAccent,
                      blurRadius: 20,
                      spreadRadius: 2,
                    ),
                  ],
                ),
                child: const Icon(
                  Icons.wifi_tethering_rounded,
                  color: Colors.white,
                  size: 34,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _RadarRingPainter extends CustomPainter {
  const _RadarRingPainter(this.progress, this.color);

  final double progress;
  final Color color;

  static const List<(double, double, double)> _rings = [
    (45, 0.0, 0.7),
    (75, 0.15, 0.85),
    (105, 0.3, 1.0),
  ];

  @override
  void paint(Canvas canvas, Size size) {
    const center = Offset(130, 130);
    final paint = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.6;

    for (final (baseRadius, ringStart, ringEnd) in _rings) {
      final localProgress =
          ((progress - ringStart) / (ringEnd - ringStart)).clamp(0.0, 1.0);
      final opacity = (1.0 - localProgress) * 0.55;
      if (localProgress <= 0 || opacity <= 0) continue;

      paint.color = color.withValues(alpha: opacity);
      canvas.drawCircle(
        center,
        baseRadius + localProgress * 55,
        paint,
      );
    }
  }

  @override
  bool shouldRepaint(_RadarRingPainter oldDelegate) =>
      oldDelegate.progress != progress || oldDelegate.color != color;
}
