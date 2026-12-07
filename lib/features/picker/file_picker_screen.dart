import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../app_routes.dart';
import '../../core/platform/app_catalog_bridge.dart';
import '../../core/platform/media_bridge.dart';
import '../../core/server/shared_file.dart';
import '../../core/utils/permission_helper.dart';
import '../../core/utils/transfer_metrics.dart';
import '../../state/share_scope.dart';
import '../../theme/app_theme.dart';
import '../common/ui_kit.dart';
import 'media_catalog.dart';

/// A selectable entry in the picker. Wraps either a device media file or an
/// installed app's APK.
class PickableItem {
  const PickableItem({
    required this.name,
    required this.path,
    required this.sizeBytes,
    required this.category,
    this.subtitle,
    this.iconBytes,
    this.contentUri,
  });

  final String name;
  final String path;
  final int sizeBytes;
  final String category;
  final String? subtitle;
  final List<int>? iconBytes;

  /// `content://` handle for a native thumbnail; null on desktop.
  final String? contentUri;

  SharedFile toSharedFile() => SharedFile.fromPath(
        filePath: path,
        customName: name,
        customSize: sizeBytes,
        ownedByApp: false,
      );
}

/// How the Music tab buckets its songs.
enum MusicGrouping { all, artist, album }

/// Parent folder name, used as the album / folder bucket for media.
String _parentFolder(String path, String fallback) {
  final parts = path.split('/').where((part) => part.isNotEmpty).toList();
  return parts.length >= 2 ? parts[parts.length - 2] : fallback;
}

/// Grandparent folder name, which is where `/Music/<artist>/<album>/x.mp3`
/// keeps the artist.
String _grandparentFolder(String path, String fallback) {
  final parts = path.split('/').where((part) => part.isNotEmpty).toList();
  return parts.length >= 3 ? parts[parts.length - 3] : fallback;
}

/// Buckets [items] by [keyOf], keeping the group names in alphabetical order so
/// the sections do not jump around between scans.
Map<String, List<PickableItem>> _groupItems(
  List<PickableItem> items,
  String Function(PickableItem) keyOf,
) {
  final buckets = <String, List<PickableItem>>{};
  for (final item in items) {
    buckets.putIfAbsent(keyOf(item), () => <PickableItem>[]).add(item);
  }
  final keys = buckets.keys.toList()..sort((a, b) => a.toLowerCase().compareTo(b.toLowerCase()));
  return {for (final key in keys) key: buckets[key]!};
}

class FilePickerScreen extends StatefulWidget {
  const FilePickerScreen({
    super.key,
    this.libraryLoader,
    this.appLoader,
    this.apkLoader,
    this.onConfirm,
  });

  /// When supplied, the picker hands the selection back instead of routing to
  /// the receive screen. The transfer room uses this to attach files mid
  /// session without leaving the room.
  final void Function(List<SharedFile> files)? onConfirm;

  /// Overridable for tests; defaults to a real device scan.
  final Future<MediaLibrary> Function()? libraryLoader;
  final Future<List<InstalledAppInfo>> Function()? appLoader;

  /// Scans storage for `.apk` files (the "Stored APKs" filter).
  final Future<List<MediaItem>> Function()? apkLoader;

  @override
  State<FilePickerScreen> createState() => _FilePickerScreenState();
}

class _FilePickerScreenState extends State<FilePickerScreen>
    with SingleTickerProviderStateMixin {
  late final TabController _tabs;
  late final Future<MediaLibrary> Function() _libraryLoader;
  late final Future<List<InstalledAppInfo>> Function() _appLoader;
  late final Future<List<MediaItem>> Function() _apkLoader;

  MediaLibrary _library = MediaLibrary.empty;
  List<InstalledAppInfo> _apps = const [];
  List<MediaItem> _storedApks = const [];
  bool _loading = true;
  bool _storedApksOnly = false;

  /// Thumbnail grid vs. one-row-per-file list. Session only; the picker is a
  /// short-lived screen, so there is nothing worth persisting.
  bool _isGridView = true;
  bool _groupPhotos = true;
  bool _groupVideos = true;
  MusicGrouping _musicGrouping = MusicGrouping.album;

  final Set<String> _selectedPaths = {};
  final Map<String, PickableItem> _selectedItems = {};

  @override
  void initState() {
    super.initState();
    _libraryLoader = widget.libraryLoader ?? (() => MediaCatalog().scan());
    _appLoader = widget.appLoader ?? AppCatalogBridge.listInstalledApps;
    _apkLoader = widget.apkLoader ?? (() => MediaCatalog().scanApks());
    _tabs = TabController(length: 5, vsync: this);
    _tabs.addListener(() {
      if (mounted) setState(() {});
    });
    _load();
  }

  @override
  void dispose() {
    _tabs.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    // Ask for media read access first: on Android 13+ a missing grant makes
    // MediaStore return only this app's own files, which reads as "0 photos".
    // Tests inject a loader, so they skip the platform prompt entirely.
    if (widget.libraryLoader == null && mounted) {
      await PermissionHelper.requestMediaPermissions(context);
      if (!mounted) return;
    }

    // Each source is settled independently: an unreadable media library must
    // not empty the Apps tab, and vice versa.
    final library = await _guard(_libraryLoader, MediaLibrary.empty);
    final apps = await _guard(_appLoader, const <InstalledAppInfo>[]);
    final apks = await _guard(_apkLoader, const <MediaItem>[]);

    if (!mounted) return;
    setState(() {
      _library = library;
      _apps = apps;
      _storedApks = apks;
      _loading = false;
    });
  }

  static Future<T> _guard<T>(Future<T> Function() load, T fallback) async {
    try {
      return await load();
    } catch (_) {
      return fallback;
    }
  }

  void _toggle(PickableItem item) {
    setState(() {
      if (_selectedPaths.contains(item.path)) {
        _selectedPaths.remove(item.path);
        _selectedItems.remove(item.path);
      } else {
        _selectedPaths.add(item.path);
        _selectedItems[item.path] = item;
      }
    });
  }

  int get _totalBytes =>
      _selectedItems.values.fold(0, (sum, item) => sum + item.sizeBytes);

  void _proceed() {
    final files = _selectedItems.values.map((e) => e.toSharedFile()).toList();

    final onConfirm = widget.onConfirm;
    if (onConfirm != null) {
      Navigator.of(context).pop();
      onConfirm(files);
      return;
    }

    final controller = ShareScope.of(context);
    // Sending nothing is a valid choice: the user may only want the room to
    // receive files or chat, which is how SHAREit behaves.
    if (files.isNotEmpty) controller.shareFiles(files);
    Navigator.of(context).pushNamed(AppRoutes.receive);
  }

  void _removeSelection(PickableItem item) {
    setState(() {
      _selectedPaths.remove(item.path);
      _selectedItems.remove(item.path);
    });
  }

  /// Opens the review drawer listing every pick across all five tabs.
  Future<void> _reviewSelection() async {
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.surface,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (ctx) => _SelectionDrawer(
        items: _selectedItems.values.toList(),
        onRemove: _removeSelection,
        onSend: () {
          Navigator.of(ctx).pop();
          _proceed();
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text(
          'Send Files',
          style: TextStyle(fontWeight: FontWeight.w700),
        ),
        actions: [
          IconButton(
            icon: Icon(
              _isGridView ? Icons.view_list_rounded : Icons.grid_view_rounded,
              color: AppColors.textSecondary,
            ),
            onPressed: () => setState(() => _isGridView = !_isGridView),
            tooltip: _isGridView ? 'List view' : 'Grid view',
          ),
        ],
        bottom: TabBar(
          controller: _tabs,
          isScrollable: true,
          tabAlignment: TabAlignment.start,
          tabs: const [
            Tab(text: 'Apps 📦'),
            Tab(text: 'Photos 📸'),
            Tab(text: 'Videos 🎬'),
            Tab(text: 'Music 🎵'),
            Tab(text: 'Files 📄'),
          ],
        ),
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : Column(
              children: [
                Expanded(
                  child: TabBarView(
                    controller: _tabs,
                    children: [
                      _AppsTab(
                        apps: _apps,
                        storedApks: _storedApks,
                        storedApksOnly: _storedApksOnly,
                        onFilterChanged: (v) => setState(() => _storedApksOnly = v),
                        selectedPaths: _selectedPaths,
                        onToggle: _toggle,
                      ),
                      _GroupedMediaTab(
                        items: _photoItems,
                        selectedPaths: _selectedPaths,
                        onToggle: _toggle,
                        isGrid: _isGridView,
                        grouped: _groupPhotos,
                        groupKeyOf: (item) => _parentFolder(item.path, 'Photos'),
                        groupLabel: 'albums',
                        groupIcon: Icons.photo_library_rounded,
                        onGroupingChanged: (value) =>
                            setState(() => _groupPhotos = value),
                        emptyIcon: Icons.image_not_supported_rounded,
                        emptyTitle: 'No photos yet',
                        emptySubtitle:
                            'Photos found on this device will appear here.',
                      ),
                      _GroupedMediaTab(
                        items: _videoItems,
                        selectedPaths: _selectedPaths,
                        onToggle: _toggle,
                        isGrid: _isGridView,
                        grouped: _groupVideos,
                        groupKeyOf: (item) => _parentFolder(item.path, 'Videos'),
                        groupLabel: 'folders',
                        groupIcon: Icons.video_library_rounded,
                        onGroupingChanged: (value) =>
                            setState(() => _groupVideos = value),
                        emptyIcon: Icons.videocam_off_rounded,
                        emptyTitle: 'No videos yet',
                        emptySubtitle:
                            'Videos found on this device will appear here.',
                      ),
                      _MusicTab(
                        items: _musicItems,
                        selectedPaths: _selectedPaths,
                        onToggle: _toggle,
                        grouping: _musicGrouping,
                        onGroupingChanged: (value) =>
                            setState(() => _musicGrouping = value),
                      ),
                      _MediaListTab(
                        items: _documentItems,
                        selectedPaths: _selectedPaths,
                        onToggle: _toggle,
                      ),
                    ],
                  ),
                ),
                _SelectionBar(
                  count: _selectedItems.length,
                  totalBytes: _totalBytes,
                  onTap: _reviewSelection,
                  onSend: _proceed,
                ),
              ],
            ),
    );
  }

  List<PickableItem> get _photoItems => _library.photos
      .map((m) => PickableItem(
            name: m.name,
            path: m.path,
            sizeBytes: m.sizeBytes,
            category: 'Images',
            contentUri: m.contentUri,
          ))
      .toList();

  List<PickableItem> get _videoItems => _library.videos
      .map((m) => PickableItem(
            name: m.name,
            path: m.path,
            sizeBytes: m.sizeBytes,
            category: 'Videos',
            contentUri: m.contentUri,
          ))
      .toList();

  List<PickableItem> get _musicItems => _library.music
      .map((m) => PickableItem(
            name: m.name,
            path: m.path,
            sizeBytes: m.sizeBytes,
            category: 'Audio',
            subtitle: m.sizeLabel,
          ))
      .toList();

  List<PickableItem> get _documentItems => _library.documents
      .map((m) => PickableItem(
            name: m.name,
            path: m.path,
            sizeBytes: m.sizeBytes,
            category: 'Documents',
            subtitle: m.sizeLabel,
          ))
      .toList();
}

class _AppsTab extends StatelessWidget {
  const _AppsTab({
    required this.apps,
    required this.storedApks,
    required this.storedApksOnly,
    required this.onFilterChanged,
    required this.selectedPaths,
    required this.onToggle,
  });

  final List<InstalledAppInfo> apps;
  final List<MediaItem> storedApks;
  final bool storedApksOnly;
  final ValueChanged<bool> onFilterChanged;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;

  @override
  Widget build(BuildContext context) {
    final installed = apps
        .map((a) => PickableItem(
              name: '${a.label}.apk',
              path: a.apkPath,
              sizeBytes: a.sizeBytes,
              category: 'Apps',
              subtitle: a.packageName,
              iconBytes: a.iconBytes,
            ))
        .toList();

    final stored = storedApks
        .map((m) => PickableItem(
              name: m.name,
              path: m.path,
              sizeBytes: m.sizeBytes,
              category: 'Apps',
              subtitle: 'Stored APK',
            ))
        .toList();

    final items = storedApksOnly ? stored : installed;

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 6),
          child: SegmentedButton<bool>(
            segments: [
              ButtonSegment(value: false, label: Text('Installed (${installed.length})')),
              ButtonSegment(value: true, label: Text('Stored APKs (${stored.length})')),
            ],
            selected: {storedApksOnly},
            onSelectionChanged: (s) => onFilterChanged(s.first),
            style: ButtonStyle(
              backgroundColor: WidgetStateProperty.resolveWith(
                (states) => states.contains(WidgetState.selected)
                    ? AppColors.primary.withValues(alpha: 0.25)
                    : AppColors.surfaceHigh,
              ),
            ),
          ),
        ),
        Expanded(
          child: items.isEmpty
              ? EmptyState(
                  icon: storedApksOnly
                      ? Icons.folder_off_rounded
                      : Icons.android_rounded,
                  title: storedApksOnly
                      ? 'No stored APKs found'
                      : 'No apps found',
                  subtitle: storedApksOnly
                      ? 'Downloaded .apk files on this device appear here.'
                      : 'Installed apps will appear here once the app catalog loads.',
                )
              : ListView.separated(
                  padding: const EdgeInsets.fromLTRB(12, 6, 12, 12),
                  itemCount: items.length,
                  separatorBuilder: (_, _) => const SizedBox(height: 8),
                  itemBuilder: (context, i) {
                    final item = items[i];
                    return _SelectableRow(
                      item: item,
                      selected: selectedPaths.contains(item.path),
                      onToggle: () => onToggle(item),
                      leading: _AppIcon(bytes: item.iconBytes),
                    );
                  },
                ),
        ),
      ],
    );
  }
}

class _AppIcon extends StatelessWidget {
  const _AppIcon({this.bytes});

  final List<int>? bytes;

  @override
  Widget build(BuildContext context) {
    if (bytes != null && bytes!.isNotEmpty) {
      return ClipRRect(
        borderRadius: BorderRadius.circular(10),
        child: Image.memory(
          Uint8List.fromList(bytes!),
          width: 42,
          height: 42,
          fit: BoxFit.cover,
          gaplessPlayback: true,
          errorBuilder: (_, _, _) => const CategoryAvatar(category: 'Apps'),
        ),
      );
    }
    return const CategoryAvatar(category: 'Apps');
  }
}

/// Thumbnail grid for media. Falls back to rows when the picker is in list
/// mode, so every category honours the toolbar toggle.
class _MediaGridTab extends StatelessWidget {
  const _MediaGridTab({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
    this.isGrid = true,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;
  final bool isGrid;

  @override
  Widget build(BuildContext context) {
    if (!isGrid) {
      return _PickableColumn(
        items: items,
        selectedPaths: selectedPaths,
        onToggle: onToggle,
      );
    }
    return _PickableGrid(
      items: items,
      selectedPaths: selectedPaths,
      onToggle: onToggle,
    );
  }
}

/// Photos or videos, optionally split into one section per folder/album.
class _GroupedMediaTab extends StatelessWidget {
  const _GroupedMediaTab({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
    required this.isGrid,
    required this.grouped,
    required this.groupKeyOf,
    required this.groupLabel,
    required this.groupIcon,
    required this.onGroupingChanged,
    required this.emptyIcon,
    required this.emptyTitle,
    required this.emptySubtitle,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;
  final bool isGrid;
  final bool grouped;
  final String Function(PickableItem) groupKeyOf;
  final String groupLabel;
  final IconData groupIcon;
  final ValueChanged<bool> onGroupingChanged;
  final IconData emptyIcon;
  final String emptyTitle;
  final String emptySubtitle;

  @override
  Widget build(BuildContext context) {
    if (items.isEmpty) {
      return EmptyState(
        icon: emptyIcon,
        title: emptyTitle,
        subtitle: emptySubtitle,
      );
    }

    final groups = _groupItems(items, groupKeyOf);

    return Column(
      children: [
        _GroupingSwitchRow(
          icon: groupIcon,
          label: 'Group by $groupLabel',
          groupCount: groups.length,
          grouped: grouped,
          onChanged: onGroupingChanged,
        ),
        Expanded(
          child: grouped
              ? ListView.builder(
                  padding: const EdgeInsets.fromLTRB(12, 4, 12, 12),
                  itemCount: groups.length,
                  itemBuilder: (context, i) {
                    final entry = groups.entries.elementAt(i);
                    return _GroupExpansionTile(
                      title: entry.key,
                      count: entry.value.length,
                      icon: groupIcon,
                      child: isGrid
                          ? _PickableGrid(
                              items: entry.value,
                              selectedPaths: selectedPaths,
                              onToggle: onToggle,
                              shrinkWrap: true,
                            )
                          : _PickableColumn(
                              items: entry.value,
                              selectedPaths: selectedPaths,
                              onToggle: onToggle,
                              shrinkWrap: true,
                            ),
                    );
                  },
                )
              : _MediaGridTab(
                  items: items,
                  selectedPaths: selectedPaths,
                  onToggle: onToggle,
                  isGrid: isGrid,
                ),
        ),
      ],
    );
  }
}

/// Music, bucketed by artist, album, or not at all.
class _MusicTab extends StatelessWidget {
  const _MusicTab({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
    required this.grouping,
    required this.onGroupingChanged,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;
  final MusicGrouping grouping;
  final ValueChanged<MusicGrouping> onGroupingChanged;

  @override
  Widget build(BuildContext context) {
    if (items.isEmpty) {
      return const EmptyState(
        icon: Icons.music_off_rounded,
        title: 'No music yet',
        subtitle: 'Audio files found on this device will appear here.',
      );
    }

    if (grouping == MusicGrouping.all) {
      return Column(
        children: [
          _MusicGroupingSelector(
            grouping: grouping,
            onChanged: onGroupingChanged,
          ),
          Expanded(
            child: _PickableColumn(
              items: items,
              selectedPaths: selectedPaths,
              onToggle: onToggle,
            ),
          ),
        ],
      );
    }

    final groups = _groupItems(
      items,
      (item) => grouping == MusicGrouping.artist
          ? _grandparentFolder(item.path, 'Unknown artist')
          : _parentFolder(item.path, 'Unknown album'),
    );

    return Column(
      children: [
        _MusicGroupingSelector(
          grouping: grouping,
          onChanged: onGroupingChanged,
        ),
        Expanded(
          child: ListView.builder(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 12),
            itemCount: groups.length,
            itemBuilder: (context, i) {
              final entry = groups.entries.elementAt(i);
              return _GroupExpansionTile(
                title: entry.key,
                count: entry.value.length,
                icon: Icons.album_rounded,
                countLabel: 'songs',
                child: _PickableColumn(
                  items: entry.value,
                  selectedPaths: selectedPaths,
                  onToggle: onToggle,
                  shrinkWrap: true,
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}

/// "All | Artist | Album" for the Music tab.
class _MusicGroupingSelector extends StatelessWidget {
  const _MusicGroupingSelector({
    required this.grouping,
    required this.onChanged,
  });

  final MusicGrouping grouping;
  final ValueChanged<MusicGrouping> onChanged;

  static const _labels = {
    MusicGrouping.all: 'All',
    MusicGrouping.artist: 'Artist',
    MusicGrouping.album: 'Album',
  };

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 10, 12, 2),
      child: Row(
        children: [
          for (final entry in _labels.entries)
            Padding(
              padding: const EdgeInsets.only(right: 6),
              child: TextButton(
                onPressed: () => onChanged(entry.key),
                style: TextButton.styleFrom(
                  foregroundColor: entry.key == grouping
                      ? AppColors.primary
                      : AppColors.textMuted,
                  backgroundColor: entry.key == grouping
                      ? AppColors.primary.withValues(alpha: 0.16)
                      : Colors.transparent,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
                  minimumSize: Size.zero,
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(18),
                  ),
                ),
                child: Text(
                  entry.value,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: entry.key == grouping
                        ? FontWeight.w700
                        : FontWeight.w500,
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// "Group by albums  ·  4 groups  [switch]".
class _GroupingSwitchRow extends StatelessWidget {
  const _GroupingSwitchRow({
    required this.icon,
    required this.label,
    required this.groupCount,
    required this.grouped,
    required this.onChanged,
  });

  final IconData icon;
  final String label;
  final int groupCount;
  final bool grouped;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 8, 0),
      child: Row(
        children: [
          Icon(icon, size: 16, color: AppColors.textMuted),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              label,
              style: const TextStyle(
                color: AppColors.textSecondary,
                fontSize: 12.5,
                fontWeight: FontWeight.w600,
              ),
            ),
          ),
          Text(
            '$groupCount groups',
            style: const TextStyle(color: AppColors.textMuted, fontSize: 11.5),
          ),
          Switch(
            value: grouped,
            onChanged: onChanged,
            materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
          ),
        ],
      ),
    );
  }
}

/// One collapsible section: folder name, item count, and its contents.
class _GroupExpansionTile extends StatelessWidget {
  const _GroupExpansionTile({
    required this.title,
    required this.count,
    required this.icon,
    required this.child,
    this.countLabel = 'items',
  });

  final String title;
  final int count;
  final IconData icon;
  final Widget child;
  final String countLabel;

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppColors.border),
      ),
      child: ExpansionTile(
        // Open by default: the user came here to pick files, not to browse
        // folder names.
        initiallyExpanded: true,
        shape: const Border(),
        collapsedShape: const Border(),
        tilePadding: const EdgeInsets.symmetric(horizontal: 14),
        childrenPadding: const EdgeInsets.fromLTRB(10, 0, 10, 12),
        iconColor: AppColors.textSecondary,
        collapsedIconColor: AppColors.textMuted,
        leading: Icon(icon, size: 20, color: AppColors.accent),
        title: Text(
          title,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: const TextStyle(
            color: AppColors.textPrimary,
            fontSize: 13.5,
            fontWeight: FontWeight.w700,
          ),
        ),
        subtitle: Text(
          '$count $countLabel',
          style: const TextStyle(color: AppColors.textMuted, fontSize: 11.5),
        ),
        children: [child],
      ),
    );
  }
}

/// Thumbnail tiles, three across.
class _PickableGrid extends StatelessWidget {
  const _PickableGrid({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
    this.shrinkWrap = false,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;

  /// True inside an expansion tile, where the outer list owns the scrolling.
  final bool shrinkWrap;

  @override
  Widget build(BuildContext context) {
    return GridView.builder(
      shrinkWrap: shrinkWrap,
      physics: shrinkWrap ? const NeverScrollableScrollPhysics() : null,
      padding: shrinkWrap ? EdgeInsets.zero : const EdgeInsets.all(12),
      gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
        crossAxisCount: 3,
        crossAxisSpacing: 8,
        mainAxisSpacing: 8,
        childAspectRatio: 0.82,
      ),
      itemCount: items.length,
      itemBuilder: (context, i) {
        final item = items[i];
        final selected = selectedPaths.contains(item.path);
        return GestureDetector(
          onTap: () => onToggle(item),
          child: Container(
            decoration: BoxDecoration(
              color: AppColors.surface,
              borderRadius: BorderRadius.circular(14),
              border: Border.all(
                color: selected ? AppColors.primary : AppColors.border,
                width: selected ? 2 : 1,
              ),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Expanded(
                  child: Stack(
                    fit: StackFit.expand,
                    children: [
                      ClipRRect(
                        borderRadius: const BorderRadius.vertical(top: Radius.circular(13)),
                        child: _Thumbnail(
                          path: item.path,
                          category: item.category,
                          contentUri: item.contentUri,
                        ),
                      ),
                      Positioned(
                        top: 6,
                        right: 6,
                        child: _CheckBubble(selected: selected),
                      ),
                    ],
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(8, 6, 8, 8),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        item.name,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: AppColors.textPrimary,
                          fontSize: 11.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        TransferMetrics.formatSize(item.sizeBytes),
                        style: const TextStyle(color: AppColors.textMuted, fontSize: 10.5),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

/// One row per file, with a thumbnail or a category icon.
class _PickableColumn extends StatelessWidget {
  const _PickableColumn({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
    this.shrinkWrap = false,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;
  final bool shrinkWrap;

  @override
  Widget build(BuildContext context) {
    return ListView.separated(
      shrinkWrap: shrinkWrap,
      physics: shrinkWrap ? const NeverScrollableScrollPhysics() : null,
      padding: shrinkWrap ? EdgeInsets.zero : const EdgeInsets.all(12),
      itemCount: items.length,
      separatorBuilder: (_, _) => const SizedBox(height: 8),
      itemBuilder: (context, i) {
        final item = items[i];
        final hasThumb = item.category == 'Images' || item.category == 'Videos';
        return _SelectableRow(
          item: item,
          selected: selectedPaths.contains(item.path),
          onToggle: () => onToggle(item),
          leading: hasThumb
              ? ClipRRect(
                  borderRadius: BorderRadius.circular(10),
                  child: SizedBox(
                    width: 42,
                    height: 42,
                    child: _Thumbnail(
                      path: item.path,
                      category: item.category,
                      contentUri: item.contentUri,
                    ),
                  ),
                )
              : CategoryAvatar(category: item.category),
        );
      },
    );
  }
}

class _Thumbnail extends StatelessWidget {
  const _Thumbnail({
    required this.path,
    required this.category,
    this.contentUri,
  });

  final String path;
  final String category;
  final String? contentUri;

  bool get _isVisual => category == 'Images' || category == 'Videos';

  @override
  Widget build(BuildContext context) {
    final image = _buildImage();
    if (category != 'Videos') return image;

    return Stack(
      fit: StackFit.expand,
      children: [
        image,
        Center(
          child: Icon(
            Icons.play_circle_fill_rounded,
            color: Colors.white.withValues(alpha: 0.85),
            size: 34,
          ),
        ),
      ],
    );
  }

  Widget _buildImage() {
    // The platform thumbnail is authoritative on Android: `content://` media
    // is not readable through dart:io under scoped storage.
    if (_isVisual && contentUri != null) {
      return _NativeThumbnail(uri: contentUri!, fallbackPath: path);
    }
    if (category == 'Images') {
      return Image.file(
        File(path),
        fit: BoxFit.cover,
        gaplessPlayback: true,
        errorBuilder: (_, _, _) => const _ThumbFallback(),
      );
    }
    return const _ThumbFallback();
  }
}

/// Decodes a thumbnail through the platform channel, once per URI.
///
/// The bytes are memoised in [MediaBridge], so a rebuild during scroll does not
/// trigger another native decode.
class _NativeThumbnail extends StatefulWidget {
  const _NativeThumbnail({required this.uri, required this.fallbackPath});

  final String uri;
  final String fallbackPath;

  @override
  State<_NativeThumbnail> createState() => _NativeThumbnailState();
}

class _NativeThumbnailState extends State<_NativeThumbnail> {
  late Future<Uint8List?> _bytes = MediaBridge.thumbnail(widget.uri);

  @override
  void didUpdateWidget(_NativeThumbnail oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.uri != widget.uri) {
      _bytes = MediaBridge.thumbnail(widget.uri);
    }
  }

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<Uint8List?>(
      future: _bytes,
      builder: (context, snapshot) {
        final bytes = snapshot.data;
        if (bytes != null) {
          return Image.memory(
            bytes,
            fit: BoxFit.cover,
            gaplessPlayback: true,
            errorBuilder: (_, _, _) => const _ThumbFallback(),
          );
        }
        if (snapshot.connectionState == ConnectionState.done) {
          return Image.file(
            File(widget.fallbackPath),
            fit: BoxFit.cover,
            gaplessPlayback: true,
            errorBuilder: (_, _, _) => const _ThumbFallback(),
          );
        }
        return const _ThumbFallback();
      },
    );
  }
}

class _ThumbFallback extends StatelessWidget {
  const _ThumbFallback();

  @override
  Widget build(BuildContext context) {
    return Container(
      color: AppColors.surfaceHigh,
      alignment: Alignment.center,
      child: const Icon(Icons.image_rounded, color: AppColors.textMuted),
    );
  }
}

class _MediaListTab extends StatelessWidget {
  const _MediaListTab({
    required this.items,
    required this.selectedPaths,
    required this.onToggle,
  });

  final List<PickableItem> items;
  final Set<String> selectedPaths;
  final void Function(PickableItem) onToggle;

  @override
  Widget build(BuildContext context) {
    if (items.isEmpty) {
      return const EmptyState(
        icon: Icons.folder_off_rounded,
        title: 'No files found',
        subtitle: 'Documents and audio on this device will appear here.',
      );
    }

    return ListView.separated(
      padding: const EdgeInsets.fromLTRB(12, 12, 12, 12),
      itemCount: items.length,
      separatorBuilder: (_, _) => const SizedBox(height: 8),
      itemBuilder: (context, i) {
        final item = items[i];
        return _SelectableRow(
          item: item,
          selected: selectedPaths.contains(item.path),
          onToggle: () => onToggle(item),
          leading: CategoryAvatar(category: item.category),
        );
      },
    );
  }
}

class _SelectableRow extends StatelessWidget {
  const _SelectableRow({
    required this.item,
    required this.selected,
    required this.onToggle,
    required this.leading,
  });

  final PickableItem item;
  final bool selected;
  final VoidCallback onToggle;
  final Widget leading;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: AppColors.surface,
      borderRadius: BorderRadius.circular(14),
      child: InkWell(
        onTap: onToggle,
        borderRadius: BorderRadius.circular(14),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(14),
            border: Border.all(
              color: selected ? AppColors.primary : AppColors.border,
              width: selected ? 1.6 : 1,
            ),
          ),
          child: Row(
            children: [
              leading,
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    TruncatedName(name: item.name, maxLength: 26),
                    const SizedBox(height: 3),
                    Text(
                      item.subtitle ?? TransferMetrics.formatSize(item.sizeBytes),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(color: AppColors.textMuted, fontSize: 12),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              _CheckBubble(selected: selected),
            ],
          ),
        ),
      ),
    );
  }
}

class _CheckBubble extends StatelessWidget {
  const _CheckBubble({required this.selected});

  final bool selected;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: 24,
      height: 24,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: selected ? AppColors.primary : Colors.black.withValues(alpha: 0.35),
        border: Border.all(
          color: selected ? AppColors.primary : Colors.white54,
          width: 1.6,
        ),
      ),
      child: selected
          ? const Icon(Icons.check_rounded, size: 16, color: Colors.white)
          : null,
    );
  }
}

class _SelectionBar extends StatelessWidget {
  const _SelectionBar({
    required this.count,
    required this.totalBytes,
    required this.onTap,
    required this.onSend,
  });

  final int count;
  final int totalBytes;
  final VoidCallback onTap;
  final VoidCallback onSend;

  @override
  Widget build(BuildContext context) {
    final hasSelection = count > 0;

    return Container(
      padding: const EdgeInsets.fromLTRB(14, 10, 14, 16),
      decoration: const BoxDecoration(
        color: AppColors.surface,
        border: Border(top: BorderSide(color: AppColors.border)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Material(
              color: hasSelection
                  ? AppColors.primary.withValues(alpha: 0.12)
                  : Colors.transparent,
              borderRadius: BorderRadius.circular(14),
              child: InkWell(
                onTap: hasSelection ? onTap : null,
                borderRadius: BorderRadius.circular(14),
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
                  child: Row(
                    children: [
                      Icon(
                        hasSelection
                            ? Icons.unfold_more_rounded
                            : Icons.checklist_rounded,
                        size: 18,
                        color: hasSelection ? AppColors.primary : AppColors.textMuted,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              hasSelection
                                  ? '$count file${count == 1 ? '' : 's'} selected'
                                  : 'Nothing selected',
                              style: TextStyle(
                                color: hasSelection
                                    ? AppColors.textPrimary
                                    : AppColors.textMuted,
                                fontWeight: FontWeight.w700,
                                fontSize: 13.5,
                              ),
                            ),
                            const SizedBox(height: 1),
                            Text(
                              hasSelection
                                  ? '${TransferMetrics.formatSize(totalBytes)} • tap to review'
                                  : 'Tap Next to just open the room',
                              style: const TextStyle(
                                color: AppColors.textMuted,
                                fontSize: 11.5,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
          const SizedBox(width: 10),
          // Always enabled: an empty selection still opens the room so the
          // user can receive or chat, which is the SHAREit behaviour.
          ElevatedButton.icon(
            onPressed: onSend,
            icon: const Icon(Icons.arrow_forward_rounded, size: 18),
            label: const Text('Next'),
          ),
        ],
      ),
    );
  }
}

/// Expandable review of every selection, across all picker tabs.
class _SelectionDrawer extends StatefulWidget {
  const _SelectionDrawer({
    required this.items,
    required this.onRemove,
    required this.onSend,
  });

  final List<PickableItem> items;
  final void Function(PickableItem) onRemove;
  final VoidCallback onSend;

  @override
  State<_SelectionDrawer> createState() => _SelectionDrawerState();
}

class _SelectionDrawerState extends State<_SelectionDrawer> {
  /// The sheet sits on its own route, so parent rebuilds do not reach it.
  /// Removals are applied here and mirrored to the picker via [onRemove].
  late List<PickableItem> _items = List.of(widget.items);

  int get _totalBytes => _items.fold(0, (sum, item) => sum + item.sizeBytes);

  void _remove(PickableItem item) {
    setState(() => _items = _items.where((e) => e.path != item.path).toList());
    widget.onRemove(item);
    // An empty review list has nothing left to show, so close it and let the
    // picker's own empty state take over.
    if (_items.isEmpty) Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final height = MediaQuery.of(context).size.height;

    return SafeArea(
      top: false,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: height * 0.72),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const SizedBox(height: 10),
            Container(
              width: 42,
              height: 4,
              decoration: BoxDecoration(
                color: AppColors.textMuted,
                borderRadius: BorderRadius.circular(2),
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 14, 20, 10),
              child: Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          'Review selection',
                          style: TextStyle(
                            color: AppColors.textPrimary,
                            fontWeight: FontWeight.w700,
                            fontSize: 16,
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '${_items.length} item${_items.length == 1 ? '' : 's'} • '
                          '${TransferMetrics.formatSize(_totalBytes)}',
                          style: const TextStyle(
                            color: AppColors.textMuted,
                            fontSize: 12.5,
                          ),
                        ),
                      ],
                    ),
                  ),
                  TextButton(
                    onPressed: widget.onSend,
                    child: const Text('Send →'),
                  ),
                ],
              ),
            ),
            const Divider(height: 1),
            Flexible(
              child: ListView.separated(
                shrinkWrap: true,
                padding: const EdgeInsets.fromLTRB(14, 10, 14, 16),
                itemCount: _items.length,
                separatorBuilder: (_, _) => const SizedBox(height: 8),
                itemBuilder: (context, i) {
                  final item = _items[i];
                  return Container(
                    padding: const EdgeInsets.fromLTRB(10, 8, 4, 8),
                    decoration: BoxDecoration(
                      color: AppColors.surfaceHigh,
                      borderRadius: BorderRadius.circular(13),
                      border: Border.all(color: AppColors.border),
                    ),
                    child: Row(
                      children: [
                        CategoryAvatar(category: item.category, size: 34),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                item.name,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(
                                  color: AppColors.textPrimary,
                                  fontSize: 13,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              const SizedBox(height: 2),
                              Text(
                                '${item.category} • ${TransferMetrics.formatSize(item.sizeBytes)}',
                                style: const TextStyle(
                                  color: AppColors.textMuted,
                                  fontSize: 11,
                                ),
                              ),
                            ],
                          ),
                        ),
                        IconButton(
                          tooltip: 'Remove ${item.name}',
                          onPressed: () => _remove(item),
                          icon: const Icon(
                            Icons.remove_circle_rounded,
                            color: AppColors.danger,
                            size: 20,
                          ),
                        ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}
