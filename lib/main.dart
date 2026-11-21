import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:path_provider/path_provider.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:open_file/open_file.dart';
import 'package:fold_browser/controllers/file_browser_controller.dart';




import 'package:fold_browser/models/file_item.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:fl_chart/fl_chart.dart';
import 'package:photo_view/photo_view.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  runApp(const FoldBrowserApp());
}

class FoldBrowserApp extends StatelessWidget {
  const FoldBrowserApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Fold Browser',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        scaffoldBackgroundColor: const Color(0xFF0A0A0A),
        colorScheme: ColorScheme.dark(
          primary: Colors.deepPurpleAccent,
          secondary: Colors.orangeAccent,
          surface: Color(0xFF1A1A1A),
          onSurface: Colors.white,
        ),
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xFF1A1A1A),
          elevation: 0,
          centerTitle: true,
          iconTheme: IconThemeData(color: Colors.white),
        ),
      ),
      home: const FileBrowserHome(),
    );
  }
}

class FileBrowserHome extends StatefulWidget {
  const FileBrowserHome({super.key});

  @override
  State<FileBrowserHome> createState() => _FileBrowserHomeState();
}

class _FileBrowserHomeState extends State<FileBrowserHome> {
  final FileBrowserController _controller = FileBrowserController();
  late Directory _currentDirectory;
  bool _isLoading = true;
  bool _isLoadingDestination = false;
  String _currentPath = "";
  String _destinationPath = "";
  String? _errorMessage;
  String? _destinationErrorMessage;
  bool _canPop = false;
  final TextEditingController _pathController = TextEditingController();
  bool _showHidden = false;
  bool _isSplitMode = false;
  String? _currentSortField;
  bool _sortAscending = true;
  final Map<String, Image> _thumbnailCache = {};

  @override
  void initState() {
    super.initState();
    _destinationPath = "/storage/emulated/0";
    _pathController.text = _destinationPath;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _requestPermissions();
    });
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      final prefs = await SharedPreferences.getInstance();
      setState(() {
        _showHidden = prefs.getBool('showHidden') ?? false;
        _controller.showHidden = _showHidden;

      });
    });
  }

  @override
  void dispose() {
    _pathController.dispose();
    _thumbnailCache.clear();
    super.dispose();
  }

  Future<void> _requestPermissions() async {
    if (Platform.isAndroid) {
      final apiLevel = await _getAndroidApiLevel();

      // Check if MANAGE_EXTERNAL_STORAGE is already granted (user may have enabled it manually)
      final manageGranted = await Permission.manageExternalStorage.isGranted;
      if (manageGranted) {
        _loadInitialDirectory();
        return;
      }

      // Android 13+ (API 33+): request media permissions which DO show dialogs
      if (apiLevel >= 33) {
        final photosStatus = await Permission.photos.request();
        final videosStatus = await Permission.videos.request();
        if (photosStatus.isGranted || videosStatus.isGranted) {
          _loadInitialDirectory();
          return;
        }
      } else {
        // Android 11-12 (API 30-32): request legacy storage permission which shows dialog
        final storageStatus = await Permission.storage.request();
        if (storageStatus.isGranted) {
          _loadInitialDirectory();
          return;
        }
      }

      // Permission denied — direct user to Settings
      setState(() {
        _errorMessage = "Permission Denied";
        _isLoading = false;
      });
      if (mounted) {
        await showDialog(
          context: context,
          barrierDismissible: false,
          builder: (ctx) => AlertDialog(
            backgroundColor: const Color(0xFF1A1A1A),
            title: const Text("Storage Access Required"),
            content: Text(apiLevel >= 33
                ? "This app needs access to your photos and videos. Please grant permission."
                : "This app needs storage permission to browse your files. Please enable it in Settings."),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx),
                child: const Text("Cancel"),
              ),
              TextButton(
                onPressed: () async {
                  Navigator.pop(ctx);
                  await openAppSettings();
                },
                child: const Text("Open Settings"),
              ),
            ],
          ),
        );
      }
    } else {
      _loadInitialDirectory();
    }
  }

  Future<int> _getAndroidApiLevel() async {
    try {
      final platform = Platform.operatingSystemVersion;
      final match = RegExp(r'Android (\d+)').firstMatch(platform);
      if (match != null) {
        return int.parse(match.group(1)!);
      }
    } catch (_) {}
    return 32;
  }



  Future<void> _loadInitialDirectory() async {
    Directory? directory;
    if (Platform.isAndroid) {
      final paths = [
        "/storage/emulated/0",
        "/storage/sdcard",
        "/mnt/sdcard",
      ];
      for (var path in paths) {
        if (Directory(path).existsSync()) {
          directory = Directory(path);
          break;
        }
      }
      directory ??= await getExternalStorageDirectory();
    } else {
      String home = Platform.environment['HOME'] ?? Platform.environment['USERPROFILE'] ?? "";
      if (home.isNotEmpty && Directory(home).existsSync()) {
        directory = Directory(home);
      } else {
        directory = await getApplicationDocumentsDirectory();
      }
    }

    if (directory != null) {
      _currentDirectory = directory;
      _currentPath = directory.path;
      _controller.setFiles([]);
      _controller.setCurrentPath(_currentPath);
      _refreshFiles();
    } else {
      setState(() {
        _errorMessage = "Could not find storage directory.";
        _isLoading = false;
      });
    }
  }

  /// List a directory and update the controller. Shared between _refreshFiles and _navigateToDirectory.
  Future<void> _listDirectory(Directory dir, {required bool isDestination}) async {

    setState(() {
      if (isDestination) {
        _isLoadingDestination = true;
      } else {
        _isLoading = true;
      }
    });

    try {
      if (!dir.existsSync()) {
        setState(() {
          if (isDestination) {
            _destinationErrorMessage = "Directory does not exist.";
          } else {
            _errorMessage = "Directory no longer exists.";
          }
          if (isDestination) {
            _isLoadingDestination = false;
          } else {
            _isLoading = false;
          }
        });
        return;
      }

      final list = dir.listSync();
      final items = list
          .map((e) => FileItem.fromEntity(e))
          .toList();

      items.sort((a, b) {
        if (a.isDirectory != b.isDirectory) return a.isDirectory ? -1 : 1;
        return a.name.compareTo(b.name);
      });

      _controller.setFiles(items);
      _controller.setCurrentPath(dir.path);
      if (isDestination) {
        setState(() {
          _destinationPath = dir.path;
          _controller.setDestinationFiles(items);
          _isLoadingDestination = false;
        });
      } else {
        setState(() {
          _currentPath = dir.path;
          _canPop = _isAtRoot(_currentPath);
          _isLoading = false;
        });
      }
    } catch (e) {
      debugPrint("Error reading directory: $e");
      setState(() {
        if (isDestination) {
          _destinationErrorMessage = "Error: ${e.toString().split('\n').first}";
        } else {
          _errorMessage = "Error reading directory: ${e.toString().split('\n').first}";
        }
        if (isDestination) {
          _isLoadingDestination = false;
        } else {
          _isLoading = false;
        }
      });
    }
  }
  bool _isAtRoot(String path) {
    return path == '/storage/emulated/0' ||
        path == '/storage/sdcard' ||
        path == '/mnt/sdcard' ||
        path == '/storage/emulated';
  }

  Future<void> _refreshFiles() async {
    await _listDirectory(_currentDirectory, isDestination: false);
  }

  Future<void> _navigateToDirectory(Directory dir) async {
    setState(() {
      _destinationErrorMessage = null;
    });
    _pathController.text = dir.path;
    _currentDirectory = dir;
    await _listDirectory(dir, isDestination: false);
  }

  void _navigateToRoot() {
    _loadInitialDirectory();
  }

  void _openFile(FileSystemEntity entity) async {
    try {
      final result = await OpenFile.open(entity.path);
      if (!mounted) return;
      if (result.type != ResultType.done) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text("Could not open file: ${result.message}")),
        );
      }
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text("Error opening file: $e")),
      );
    }
  }

  Future<void> _handleRename(BuildContext context) async {
    if (_controller.selectedIds.isEmpty) return;
    if (_controller.selectedIds.length > 1) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text("Select only one item to rename.")),
      );
      return;
    }

    final item = _controller.filteredFiles.firstWhere(
      (f) => _controller.selectedIds.contains(f.id),
    );
    final controller = TextEditingController(text: item.name);

    await showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Rename"),
        content: TextField(
          controller: controller,
          autofocus: true,
          decoration: const InputDecoration(hintText: "New name"),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text("Cancel"),
          ),
          TextButton(
            onPressed: () async {
              final name = controller.text.trim();
              if (name.isEmpty) return;
              try {
                await _controller.rename(item, name);
                if (mounted) setState(() {});
                if (mounted) Navigator.pop(ctx);
              } catch (e) {
                if (mounted) {
                  ScaffoldMessenger.of(context).showSnackBar(
                    SnackBar(content: Text("Error: $e")),
                  );
                }
              }
            },
            child: const Text("Rename"),
          ),
        ],
      ),
    );
    controller.dispose();
  }

  Future<void> _handleDelete(BuildContext context) async {
    if (_controller.selectedIds.isEmpty) return;

    final count = _controller.selectedIds.length;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Delete"),
        content: Text("Delete $count item(s)? This cannot be undone."),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text("Cancel"),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text("Delete", style: TextStyle(color: Colors.redAccent)),
          ),
        ],
      ),
    );

    if (confirmed == true) {
      try {
        final items = _controller.filteredFiles
            .where((f) => _controller.selectedIds.contains(f.id))
            .toList();
        await _controller.delete(items);
        if (mounted) setState(() {});
      } catch (e) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text("Error deleting: $e")),
          );
        }
      }
    }
  }

  Future<void> _handleCopy() async {
    _controller.copySelection();
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text("${_controller.selectedIds.length} item(s) copied"),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _handleCut() async {
    final count = _controller.selectedIds.length;
    _controller.cutSelection();
    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text("$count item(s) cut"),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _handlePaste() async {
    try {
      await _controller.paste();
      if (mounted) setState(() {});
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text("Paste complete")),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text("Error pasting: $e")),
        );
      }
    }
  }

  Future<void> _handleMoveBatch() async {
    final controller = TextEditingController(text: _destinationPath);
    await showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Move to..."),
        content: TextField(
          controller: controller,
          decoration: const InputDecoration(hintText: "Target path"),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text("Cancel"),
          ),
          TextButton(
            onPressed: () async {
              final path = controller.text.trim();
              if (path.isEmpty) return;
              final dir = Directory(path);
              if (!await dir.exists()) {
                if (mounted) {
                  ScaffoldMessenger.of(context).showSnackBar(
                    const SnackBar(content: Text("Directory does not exist")),
                  );
                }
                return;
              }
              try {
                await _controller.moveBatch(dir);
                if (mounted) setState(() {});
                if (mounted) Navigator.pop(ctx);
              } catch (e) {
                if (mounted) {
                  ScaffoldMessenger.of(context).showSnackBar(
                    SnackBar(content: Text("Error: $e")),
                  );
                }
              }
            },
            child: const Text("Move"),
          ),
        ],
      ),
    );
    controller.dispose();
  }

  Future<void> _handleCreateFolder() async {
    final controller = TextEditingController();
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("New Folder"),
        content: TextField(
          controller: controller,
          autofocus: true,
          decoration: const InputDecoration(hintText: "Folder name"),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text("Cancel"),
          ),
          TextButton(
            onPressed: () {
              final name = controller.text.trim();
              if (name.isEmpty) return;
              final invalid = RegExp(r'[<>"|?*]');
              if (invalid.hasMatch(name) || name.endsWith('.') || name.endsWith(' ')) {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text("Folder name contains invalid characters")),
                );
                return;
              }
              Navigator.pop(ctx, true);
            },
            child: const Text("Create"),
          ),
        ],
      ),
    );

    if (confirmed == true && mounted) {
      final name = controller.text.trim();
      try {
        await _controller.createFolder(name);
        setState(() {});
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text("Folder '$name' created")),
          );
        }
      } catch (e) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text("Error creating folder: $e")),
          );
        }
      }
    }
    controller.dispose();
  }

  void _showFileInfo(FileItem item) {
    final stat = item.entity.statSync();
    final sizeStr = item.isDirectory ? "Folder" : _formatSize(item.size);
    final typeStr = item.isDirectory ? "Folder" : item.fileType.name.toUpperCase();
    final pathStr = item.entity.path;
    final modified = stat.modified.toString().split('.').first;
    final accessed = stat.accessed.toString().split('.').first;

    showModalBottomSheet(
      context: context,
      backgroundColor: const Color(0xFF1A1A1A),
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: Colors.deepPurpleAccent.withValues(alpha: 0.2),
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: _buildFileIcon(item),
                  ),
                  const SizedBox(width: 16),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          item.name.isEmpty ? "Unnamed" : item.name,
                          style: const TextStyle(
                            fontSize: 18,
                            fontWeight: FontWeight.w600,
                            color: Colors.white,
                          ),
                          overflow: TextOverflow.ellipsis,
                        ),
                        const SizedBox(height: 4),
                        Text(
                          typeStr,
                          style: TextStyle(color: Colors.grey.shade400, fontSize: 13),
                        ),
                      ],
                    ),
                  ),
                  IconButton(
                    icon: const Icon(Icons.close, color: Colors.grey),
                    onPressed: () => Navigator.pop(ctx),
                    padding: EdgeInsets.zero,
                    constraints: const BoxConstraints(),
                  ),
                ],
              ),
              const SizedBox(height: 24),
              _infoRow("Size", sizeStr),
              _infoRow("Modified", modified),
              _infoRow("Accessed", accessed),
              _infoRow("Path", pathStr),
              const SizedBox(height: 24),
              Row(
                children: [
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: () {
                        Clipboard.setData(ClipboardData(text: pathStr));
                        Navigator.pop(ctx);
                        ScaffoldMessenger.of(context).showSnackBar(
                          const SnackBar(content: Text("Path copied")),
                        );
                      },
                      icon: const Icon(Icons.copy, size: 16),
                      label: const Text("Copy Path"),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: () {
                        Navigator.pop(ctx);
                        ScaffoldMessenger.of(context).showSnackBar(
                          const SnackBar(content: Text("Share not implemented")),
                        );
                      },
                      icon: const Icon(Icons.share, size: 16),
                      label: const Text("Share"),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _infoRow(String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 70,
            child: Text(
              label,
              style: TextStyle(color: Colors.grey.shade500, fontSize: 13),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: const TextStyle(color: Colors.white, fontSize: 13),
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
            ),
          ),
        ],
      ),
    );
  }

  void _showStorageChart() {
    final usage = _controller.getStorageUsage();
    if (usage.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text("No files to analyze")),
      );
      return;
    }

    final total = usage.values.fold<int>(0, (sum, s) => sum + s);
    final colorMap = <FileType, Color>{
      FileType.image: Colors.pinkAccent,
      FileType.video: Colors.blueAccent,
      FileType.audio: Colors.purpleAccent,
      FileType.document: Colors.blue,
      FileType.archive: Colors.amberAccent,
      FileType.apk: Colors.greenAccent,
      FileType.other: Colors.grey,
    };
    final labelMap = <String, String>{
      'image': 'Images',
      'video': 'Videos',
      'audio': 'Audio',
      'document': 'Documents',
      'archive': 'Archives',
      'apk': 'APKs',
      'other': 'Other',
    };

    final pieData = usage.entries
        .where((e) => e.value > 0)
        .map((e) => PieChartSectionData(
              value: e.value.toDouble(),
              title: "${labelMap[e.key.name] ?? e.key.name}\n${_formatSize(e.value)}",
              color: colorMap[e.key] ?? Colors.grey,
              radius: 60,
              titleStyle: const TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: Colors.white),
            ))
        .toList();

    showModalBottomSheet(
      context: context,
      backgroundColor: const Color(0xFF1A1A1A),
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                "Storage Usage",
                style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600, color: Colors.white),
              ),
              const SizedBox(height: 4),
              Text(
                _formatSize(total),
                style: TextStyle(color: Colors.grey.shade400, fontSize: 13),
              ),
              const SizedBox(height: 24),
              SizedBox(
                height: 240,
                child: PieChart(PieChartData(
                  sections: pieData,
                  centerSpaceRadius: 50,
                  sectionsSpace: 2,
                  borderData: FlBorderData(show: false),




                )),
              ),
              const SizedBox(height: 16),
              Wrap(
                spacing: 12,
                runSpacing: 8,
                children: usage.entries
                    .where((e) => e.value > 0)
                    .map((e) => Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Container(
                              width: 12,
                              height: 12,
                              decoration: BoxDecoration(
                                color: colorMap[e.key] ?? Colors.grey,
                                shape: BoxShape.circle,
                              ),
                            ),
                            const SizedBox(width: 6),
                            Text(
                              "${labelMap[e.key.name] ?? e.key.name}: ${_formatSize(e.value)}",
                              style: const TextStyle(color: Colors.white70, fontSize: 12),
                            ),
                          ],
                        ))
                    .toList(),
              ),
            ],
          ),
        ),
      ),
    );
  }

  void _showImageViewer(FileItem item) {
    Navigator.push(
      context,
      MaterialPageRoute(
        builder: (ctx) => Scaffold(
          backgroundColor: Colors.black,
          appBar: AppBar(
            backgroundColor: Colors.black,
            iconTheme: const IconThemeData(color: Colors.white),
            actions: [
              IconButton(
                icon: const Icon(Icons.info_outline),
                onPressed: () {
                  Navigator.pop(ctx);
                  _showFileInfo(item);
                },
              ),
            ],
          ),
          body: PhotoView(
            imageProvider: FileImage(File(item.entity.path)),
            minScale: PhotoViewComputedScale.contained * 0.8,
            maxScale: PhotoViewComputedScale.covered * 2,


          ),
        ),
      ),
    );
  }

  void _showExtractMenu(FileItem item) {
    showModalBottomSheet(
      context: context,
      backgroundColor: const Color(0xFF1A1A1A),
      builder: (ctx) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.folder_open, color: Colors.deepPurpleAccent),
              title: const Text("Extract Here"),
              onTap: () {
                Navigator.pop(ctx);
                _handleExtractArchive(item);
              },
            ),
            ListTile(
              leading: const Icon(Icons.info_outline, color: Colors.grey),
              title: const Text("Info"),
              onTap: () {
                Navigator.pop(ctx);
                _showFileInfo(item);
              },
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _handleExtractArchive(FileItem item) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Extract Archive"),
        content: Text("Extract '${item.name}' to current directory?"),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text("Cancel"),
          ),
          TextButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text("Extract"),
          ),
        ],
      ),
    );

    if (confirmed == true && mounted) {
      try {
        final count = await _controller.extractArchive(item);
        if (mounted) {
          setState(() {});
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text("Extracted $count file(s)")),
          );
        }
      } catch (e) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text("Extraction failed: $e")),
          );
        }
      }
    }
  }

  String _formatSize(int bytes) {
    if (bytes == 0) return "—";
    const units = ['B', 'KB', 'MB', 'GB'];
    int i = 0;
    double size = bytes.toDouble();
    while (size >= 1024 && i < units.length - 1) {
      size /= 1024;
      i++;
    }
    return "${size.toStringAsFixed(size >= 100 ? 0 : 1)} ${units[i]}";
  }

  void _toggleSplitMode() {
    setState(() {
      _isSplitMode = !_isSplitMode;
    });
  }

  void _toggleSort(String field) {
    setState(() {
      if (_currentSortField == field) {
        _sortAscending = !_sortAscending;
      } else {
        _currentSortField = field;
        _sortAscending = true;
      }
    });
    // Wire to controller sort option
    final sortOption = field == 'name'
        ? SortOption.name
        : field == 'size'
            ? SortOption.size
            : SortOption.date;
    _controller.updateSort(sortOption);
  }

  @override
  Widget build(BuildContext context) {
    final width = MediaQuery.of(context).size.width;
    final isCompact = width < 600;
    final isMedium = width >= 600 && width < 840;
    final isExpanded = width >= 840;
    final selectedCount = _controller.selectedIds.length;

    final bool canShowSplit = isMedium || isExpanded;
    final bool shouldShowSplit = _isSplitMode && canShowSplit;

    return PopScope(
      canPop: _canPop,
      onPopInvoked: _handleBackNavigation,
      child: Scaffold(
        appBar: AppBar(
          title: Text(_currentPath.split(Platform.pathSeparator).last.isEmpty
              ? "Root"
              : _currentPath.split(Platform.pathSeparator).last),
          leading: IconButton(
            icon: const Icon(Icons.menu),
            onPressed: () => _showNavigationDrawer(),
          ),
          actions: [
            if (canShowSplit)
              IconButton(
                icon: Icon(_isSplitMode ? Icons.dashboard : Icons.grid_on),
                onPressed: _toggleSplitMode,
                tooltip: _isSplitMode ? "Exit split view" : "Enable split view",
              ),
            if (selectedCount > 0)
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: 8),
                child: Text(
                  "$selectedCount selected",
                  style: const TextStyle(color: Colors.deepPurpleAccent),
                ),
              ),
            if (selectedCount > 0 && selectedCount < _controller.filteredFiles.length)
              IconButton(
                icon: const Icon(Icons.select_all),
                onPressed: () {
                  setState(() {
                    _controller.selectAll();
                  });
                },
                tooltip: "Select All",
              ),
            if (selectedCount > 0)
              IconButton(
                icon: const Icon(Icons.deselect),
                onPressed: () {
                  setState(() {
                    _controller.selectNone();
                  });
                },
                tooltip: "Select None",
              ),
            IconButton(
              icon: const Icon(Icons.refresh),
              onPressed: _refreshFiles,
              tooltip: "Refresh",
            ),
            IconButton(
              icon: const Icon(Icons.add_circle_outline),
              onPressed: _handleCreateFolder,
              tooltip: "New Folder",
            ),
            if (selectedCount > 0)
              PopupMenuButton<String>(
                icon: const Icon(Icons.more_vert),
                itemBuilder: (ctx) => [
                  const PopupMenuItem(value: 'move', child: Text("Move")),
                  const PopupMenuItem(value: 'rename', child: Text("Rename")),
                  const PopupMenuItem(value: 'delete', child: Text("Delete")),
                  const PopupMenuItem(value: 'copy', child: Text("Copy")),
                  const PopupMenuItem(value: 'cut', child: Text("Cut")),
                  const PopupMenuItem(value: 'clear', child: Text("Clear Selection")),
                ],
                onSelected: (value) {
                  switch (value) {
                    case 'move':
                      _handleMoveBatch();
                      break;
                    case 'rename':
                      _handleRename(context);
                      break;
                    case 'delete':
                      _handleDelete(context);
                      break;
                    case 'copy':
                      _handleCopy();
                      break;
                    case 'cut':
                      _handleCut();
                      break;
                    case 'clear':
                      setState(() => _controller.clearSelection());
                      break;
                  }
                },
              )
            else
              IconButton(
                icon: const Icon(Icons.search),
                onPressed: () => _showSearchDialog(),
              ),
          ],
        ),
        body: _errorMessage != null
            ? _buildErrorView()
            : isCompact
                ? _buildNarrowLayout()
                : shouldShowSplit
                    ? LayoutBuilder(
                        builder: (ctx, constraints) => _buildAdaptiveSplitLayout(constraints.maxWidth),
                      )
                    : _buildNarrowLayout(),
      ),
    );
  }


  void _handleBackNavigation(bool didPop) {
    if (didPop) return;
    final parts = _currentPath.split(Platform.pathSeparator).where((p) => p.isNotEmpty).toList();
    if (parts.length <= 1) return;
    final parentPath = Directory(_currentPath).parent.path;
    if (parentPath.isNotEmpty && parentPath != _currentPath) {
      _navigateToDirectory(Directory(parentPath));
    }
  }

  Widget _buildErrorView() {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(32),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.error_outline, size: 64, color: Colors.redAccent),
            const SizedBox(height: 16),
            Text(
              _errorMessage!,
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 18),
            ),
            const SizedBox(height: 24),
            ElevatedButton.icon(
              onPressed: () async {
                await openAppSettings();
                if (mounted) setState(() => _errorMessage = null);
              },
              icon: const Icon(Icons.settings),
              label: const Text("Open Settings"),
            ),
            const SizedBox(height: 12),
            TextButton(
              onPressed: _refreshFiles,
              child: const Text("Try Again"),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildAdaptiveSplitLayout(double width) {
    double ratio;
    if (width >= 1000) {
      ratio = 0.65;
    } else if (width >= 840) {
      ratio = 0.6;
    } else {
      ratio = 0.55;
    }

    return Row(
      children: [
        SizedBox(
          width: width * ratio,
          child: _buildFileList(isDestination: false),
        ),
        const VerticalDivider(
          width: 1,
          thickness: 1,
          color: Colors.grey,
        ),
        SizedBox(
          width: width * (1 - ratio),
          child: _buildDestinationPanel(),
        ),
      ],
    );
  }

  Widget _buildNarrowLayout() {
    return _buildFileList(isDestination: true);
  }

  Widget _buildFileList({required bool isDestination}) {
    return Column(
      children: [
        _buildBreadcrumb(isDestination),
        if (!isDestination) _buildSortBar(),
        if (_controller.selectedIds.isNotEmpty)
          Container(
            color: const Color(0xFF1A1A1A),
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
            child: Row(
              children: [
                Checkbox(
                  value: _controller.selectedIds.length == _controller.filteredFiles.length,
                  onChanged: (val) {
                    setState(() {
                      if (val == true) {
                        _controller.selectAll();
                      } else {
                        _controller.selectNone();
                      }
                    });
                  },
                  side: const BorderSide(color: Colors.grey),
                ),
                const SizedBox(width: 8),
                Text(
                  _controller.selectedIds.length == _controller.filteredFiles.length
                      ? "Select All Deselected"
                      : "Select All",
                  style: const TextStyle(color: Colors.deepPurpleAccent, fontSize: 14),
                ),
              ],
            ),
          ),
        Expanded(child: _buildFileListBody(isDestination)),
      ],
    );
  }

  Widget _buildSortBar() {
    return Container(
      color: const Color(0xFF1A1A1A),
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
      child: Row(
        children: [
          const Text(
            "Sort by: ",
            style: TextStyle(color: Colors.grey, fontSize: 12),
          ),
          _buildSortChip("Name", "name"),
          const SizedBox(width: 8),
          _buildSortChip("Size", "size"),
          const SizedBox(width: 8),
          _buildSortChip("Date", "date"),
        ],
      ),
    );
  }

  Widget _buildSortChip(String label, String field) {
    final isActive = _currentSortField == field;
    return GestureDetector(
      onTap: () => _toggleSort(field),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
        decoration: BoxDecoration(
          color: isActive ? Colors.deepPurpleAccent : Colors.transparent,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: isActive ? Colors.deepPurpleAccent : Colors.grey.shade700),
        ),
        child: Text(
          label,
          style: TextStyle(
            color: isActive ? Colors.white : Colors.grey,
            fontSize: 12,
          ),
        ),
      ),
    );
  }

  Widget _buildBreadcrumb(bool isDestination) {
    final path = isDestination ? _destinationPath : _currentPath;
    final parts = path.split(Platform.pathSeparator).where((p) => p.isNotEmpty).toList();
    final currentName = parts.isEmpty || parts.last.isEmpty ? "Root" : parts.last;

    return Container(
      color: const Color(0xFF1A1A1A),
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      child: Row(
        children: [
          IconButton(
            icon: const Icon(Icons.home, size: 20),
            onPressed: _navigateToRoot,
            tooltip: "Home",
            padding: EdgeInsets.zero,
            constraints: const BoxConstraints(),
          ),
          if (parts.length > 1)
            IconButton(
              icon: const Icon(Icons.arrow_upward, size: 20),
              onPressed: () {
                final parent = Directory(path).parent;
                _navigateToDirectory(parent);
              },
              tooltip: "Parent directory",
              padding: EdgeInsets.zero,
              constraints: const BoxConstraints(),
            ),
          const SizedBox(width: 4),
          ..._buildBreadcrumbSegments(parts, isDestination),
          const SizedBox(width: 4),
          Expanded(
            child: Text(
              currentName,
              style: const TextStyle(
                fontSize: 16,
                fontWeight: FontWeight.w600,
                color: Colors.white,
              ),
              overflow: TextOverflow.ellipsis,
            ),
          ),
          if (isDestination)
            IconButton(
              icon: const Icon(Icons.folder_open, size: 20),
              onPressed: _showDestinationPicker,
              tooltip: "Change destination",
              padding: EdgeInsets.zero,
              constraints: const BoxConstraints(),
            ),
        ],
      ),
    );
  }


  List<Widget> _buildBreadcrumbSegments(List<String> parts, bool isDestination) {
    final List<Widget> widgets = [];
    String accumulated = "";
    for (var i = 0; i < parts.length - 1; i++) {
      if (accumulated.isEmpty) {
        accumulated = parts[i];
      } else {
        accumulated = "$accumulated${Platform.pathSeparator}$parts[i]";
      }
      widgets.add(
        InkWell(
          onTap: () => _navigateToDirectory(Directory(accumulated)),
          child: Text(
            parts[i],
            style: const TextStyle(color: Colors.deepPurpleAccent, fontSize: 16),
          ),
        ),
      );
      widgets.add(const Text(
        " / ",
        style: TextStyle(color: Colors.grey, fontSize: 16),
      ));
    }
    return widgets;
  }

  Widget _buildFileIcon(FileItem file) {
    final fileType = file.fileType;
    final isImage = fileType == FileType.image;
    final isVideo = fileType == FileType.video;

    if (isImage || isVideo) {
      final cachedImage = _thumbnailCache[file.id];
      if (cachedImage != null) {
        return SizedBox(
          width: 40,
          height: 40,
          child: ClipRRect(
            borderRadius: BorderRadius.circular(6),
            child: cachedImage,
          ),
        );
      }
      return FutureBuilder<Image>(
        future: _loadThumbnail(file.entity.path),
        builder: (context, snapshot) {
          if (snapshot.hasData) {
            _thumbnailCache[file.id] = snapshot.data!;
            return SizedBox(
              width: 40,
              height: 40,
              child: ClipRRect(
                borderRadius: BorderRadius.circular(6),
                child: snapshot.data!,
              ),
            );
          }
          return Icon(
            isImage ? Icons.image : Icons.videocam,
            color: Colors.grey,
            size: 28,
          );
        },
      );
    }

    IconData icon;
    Color color;
    switch (fileType) {
      case FileType.folder:
        icon = Icons.folder;
        color = Colors.orangeAccent;
        break;
      case FileType.image:
        icon = Icons.image;
        color = Colors.pinkAccent;
        break;
      case FileType.video:
        icon = Icons.videocam;
        color = Colors.blueAccent;
        break;
      case FileType.audio:
        icon = Icons.music_note;
        color = Colors.purpleAccent;
        break;
      case FileType.document:
        icon = Icons.description;
        color = Colors.blueAccent;
        break;
      case FileType.archive:
        icon = Icons.archive;
        color = Colors.amberAccent;
        break;
      case FileType.apk:
        icon = Icons.android;
        color = Colors.greenAccent;
        break;
      case FileType.other:
        icon = Icons.insert_drive_file;
        color = Colors.grey;
        break;
    }

    return Icon(icon, color: color, size: 28);
  }

  Future<Image> _loadThumbnail(String path) async {
    try {
      final file = File(path);
      if (!await file.exists()) return Image.asset('');
      final bytes = await file.readAsBytes();
      return Image.memory(bytes);
    } catch (e) {
      debugPrint('Error loading thumbnail: $e');
      return Image.asset('');
    }
  }

  Widget _buildFileListBody(bool isDestination) {
    if (isDestination) {
      if (_isLoadingDestination) {
        return const Center(child: CircularProgressIndicator());
      }
      if (_destinationErrorMessage != null) {
        return Center(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Text(
              _destinationErrorMessage!,
              style: const TextStyle(color: Colors.redAccent),
            ),
          ),
        );
      }
      if (_controller.destinationFiles.isEmpty) {
        return const Center(child: Text("No files"));
      }
    } else {
      if (_isLoading) {
        return const Center(child: CircularProgressIndicator());
      }
      if (_controller.filteredFiles.isEmpty) {
        return const Center(child: Text("No files"));
      }
    }

    final files = isDestination ? _controller.destinationFiles : _controller.filteredFiles;

    return ListView.builder(
      padding: const EdgeInsets.symmetric(vertical: 4),
      itemCount: files.length,
      itemBuilder: (context, index) {
        final file = files[index];
        final isSelected = _controller.selectedIds.contains(file.id);
        final isDir = file.isDirectory;

        return Container(
          margin: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
          decoration: BoxDecoration(
            color: isSelected
                ? Colors.deepPurpleAccent.withValues(alpha: 0.15)
                : Colors.transparent,
            borderRadius: BorderRadius.circular(8),
          ),
          child: ListTile(
            leading: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Checkbox(
                  value: isSelected,
                  onChanged: (val) {
                    setState(() {
                      if (val == true) {
                        _controller.selectedIds.add(file.id);
                      } else {
                        _controller.selectedIds.remove(file.id);
                      }
                    });
                  },
                  side: const BorderSide(color: Colors.grey),
                ),
                const SizedBox(width: 8),
                _buildFileIcon(file),
              ],
            ),
            title: Text(
              file.name.isEmpty ? "Unnamed" : file.name,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
            subtitle: Text(
              isDir ? "Folder" : _formatSize(file.size),
              style: TextStyle(color: Colors.grey.shade400, fontSize: 12),
            ),
            trailing: isDestination
                ? null
                : Text(
                    isDir ? "" : _formatSize(file.size),
                    style: TextStyle(color: Colors.grey.shade400, fontSize: 12),
                  ),
            onTap: () {
              if (isDir) {
                _navigateToDirectory(Directory(file.entity.path));
              } else if (file.fileType == FileType.image) {
                _showImageViewer(file);
              } else {
                _openFile(file.entity);
              }
            },
            onLongPress: () {
              setState(() {
                _controller.toggleSelection(file.id);
              });
              Future.delayed(const Duration(milliseconds: 200), () {
                if (file.fileType == FileType.archive) {
                  _showExtractMenu(file);
                } else {
                  _showFileInfo(file);
                }
              });
            },
          ),
        );
      },
    );
  }

  Widget _buildDestinationPanel() {
    return Container(
      color: const Color(0xFF151515),
      child: Column(
        children: [
          _buildBreadcrumb(true),
          Expanded(
            child: _buildFileListBody(true),
          ),
          if (_controller.clipboard != null && _controller.clipboard!.isNotEmpty)
            Container(
              padding: const EdgeInsets.all(12),
              color: const Color(0xFF1A1A1A),
              child: Row(
                children: [
                  const Icon(Icons.content_paste, color: Colors.deepPurpleAccent),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      "${_controller.clipboard!.length} item(s) in clipboard",
                      style: const TextStyle(color: Colors.white70),
                    ),
                  ),
                  ElevatedButton(
                    onPressed: _handlePaste,
                    child: const Text("Paste"),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  void _showNavigationDrawer() {
    showModalBottomSheet(
      context: context,
      backgroundColor: const Color(0xFF1A1A1A),
      builder: (ctx) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.home, color: Colors.deepPurpleAccent),
              title: const Text("Home"),
              onTap: () { Navigator.pop(ctx); _navigateToRoot(); },
            ),
            ListTile(
              leading: const Icon(Icons.refresh, color: Colors.deepPurpleAccent),
              title: const Text("Refresh"),
              onTap: () { Navigator.pop(ctx); _refreshFiles(); },
            ),
            SwitchListTile(
              title: const Text("Show Hidden Files"),
              value: _showHidden,
              onChanged: (val) async {
                final prefs = await SharedPreferences.getInstance();
                await prefs.setBool('showHidden', val);
                setState(() {
                  _showHidden = val;
                  _controller.showHidden = val;

                });
                Navigator.pop(ctx);
              },
            ),
            ListTile(
              leading: const Icon(Icons.folder_open, color: Colors.deepPurpleAccent),
              title: const Text("Browse Destination"),
              onTap: () { Navigator.pop(ctx); _showDestinationPicker(); },
            ),
            ListTile(
              leading: const Icon(Icons.search, color: Colors.deepPurpleAccent),
              title: const Text("Search"),
              onTap: () { Navigator.pop(ctx); _showSearchDialog(); },
            ),
            ListTile(
              leading: const Icon(Icons.pie_chart, color: Colors.deepPurpleAccent),
              title: const Text("Storage Usage"),
              onTap: () { Navigator.pop(ctx); _showStorageChart(); },
            ),
          ],
        ),
      ),
    );
  }

  void _showDestinationPicker() {
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Select Destination"),
        content: SizedBox(
          width: double.maxFinite,
          child: ListView(
            shrinkWrap: true,
            children: [
              _buildLocationTile("/storage/emulated/0", "Internal Storage"),
              _buildLocationTile("/storage/sdcard", "SD Card"),
              _buildLocationTile("/data/local/tmp", "System Temp"),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text("Cancel"),
          ),
        ],
      ),
    );
  }

  Widget _buildLocationTile(String path, String label) {
    return ListTile(
      leading: const Icon(Icons.folder),
      title: Text(label),
      subtitle: Text(path, style: const TextStyle(fontSize: 12)),
      onTap: () {
        Navigator.pop(context);
        _navigateToDirectory(Directory(path));
      },
    );
  }

  void _showSearchDialog() {
    final controller = TextEditingController();
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF1A1A1A),
        title: const Text("Search Files"),
        content: TextField(
          controller: controller,
          autofocus: true,
          decoration: const InputDecoration(hintText: "Search..."),
          onChanged: _controller.updateSearch,
        ),
        actions: [
          TextButton(
            onPressed: () {
              _controller.updateSearch("");
              Navigator.pop(ctx);
            },
            child: const Text("Clear"),
          ),
        ],
      ),
    );
    controller.dispose();
  }
}
