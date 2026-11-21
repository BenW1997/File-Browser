import 'dart:io';
import 'package:flutter/material.dart';
import 'package:archive/archive.dart';
import 'package:fold_browser/models/file_item.dart';

enum SortOption { name, size, date }

class FileBrowserController {
  List<FileItem> _allFiles = [];
  List<FileItem> _filteredFiles = [];
  List<FileItem> _destinationFiles = [];
  final Set<String> _selectedIds = {};
  List<FileItem>? _clipboard;
  String _searchQuery = "";
  bool _showHidden = false;
  SortOption _currentSort = SortOption.name;
  String _currentPath = "";
  List<FileItem> get destinationFiles => _destinationFiles;
  void setDestinationFiles(List<FileItem> files) {
    _destinationFiles = files;
  }

  List<FileItem> get allFiles => _allFiles;
  List<FileItem> get filteredFiles => _filteredFiles;
  Set<String> get selectedIds => _selectedIds;
  List<FileItem>? get clipboard => _clipboard;
  String get currentPath => _currentPath;
  set showHidden(bool value) => _showHidden = value;
  bool get showHidden => _showHidden;
  void toggleShowHidden() => _showHidden = !_showHidden;

  void setFiles(List<FileItem> files) {
    _allFiles = files;
    _applyFilters();
  }

  void setCurrentPath(String path) {
    _currentPath = path;
  }

  void updateSearch(String query) {
    _searchQuery = query;
    _applyFilters();
  }

  void updateSort(SortOption option) {
    _currentSort = option;
    _applyFilters();
  }

  void toggleSelection(String id) {
    if (_selectedIds.contains(id)) {
      _selectedIds.remove(id);
    } else {
      _selectedIds.add(id);
    }
  }
  void selectAll() {
    for (final item in _filteredFiles) {
      _selectedIds.add(item.id);
    }
  }

  void selectNone() {
    _selectedIds.clear();
  }

  void clearSelection() {
    _selectedIds.clear();
  }

  void copySelection() {
    final selected = _filteredFiles.where((f) => _selectedIds.contains(f.id)).toList();
    if (selected.isNotEmpty) {
      _clipboard = List.from(selected);
    }
  }

  void cutSelection() {
    final selected = _filteredFiles.where((f) => _selectedIds.contains(f.id)).toList();
    if (selected.isNotEmpty) {
      _clipboard = List.from(selected);
      _selectedIds.clear();
      for (var item in selected) {
        _allFiles.removeWhere((f) => f.id == item.id);
      }
      _applyFilters();
    }
  }

  Future<void> paste() async {
    if (_clipboard == null || _clipboard!.isEmpty) return;

    final targetDir = Directory(_currentPath);
    if (!targetDir.existsSync()) return;

    for (var item in _clipboard!) {
      final newPath = _resolveCollisionPath(targetDir, item.name);
      if (newPath == null) continue;

      try {
        await item.entity.rename(newPath);
        _allFiles.removeWhere((f) => f.id == item.id);
        _allFiles.add(_updateItemPath(item, newPath));
      } catch (e) {
        debugPrint("Paste error: $e");
      }
    }
    _clipboard = null;
    _applyFilters();
  }

  Future<void> rename(FileItem item, String newName) async {
    final oldPath = item.entity.path;
    final newPath = _buildPath(item, newName);

    if (newPath == oldPath) return;

    try {
      if (await File(newPath).exists()) {
        throw Exception("File already exists");
      }
      await item.entity.rename(newPath);
      _allFiles.removeWhere((f) => f.id == oldPath);
      _allFiles.add(_updateItemPath(item, newPath));
      _applyFilters();
    } catch (e) {
      debugPrint("Rename error: $e");
      rethrow;
    }
  }

  Future<void> delete(List<FileItem> items) async {
    for (var item in items) {
      try {
        if (item.isDirectory) {
          item.entity.deleteSync();
        } else {
          await item.entity.delete();
        }
      } catch (e) {
        debugPrint("Delete error: $e");
        rethrow;
      }
    }
    _allFiles.removeWhere((f) => items.any((i) => i.id == f.id));
    _applyFilters();
  }

  Future<void> moveBatch(Directory targetDir) async {
    if (_selectedIds.isEmpty) return;
    if (!targetDir.existsSync()) return;

    final selectedItems = _filteredFiles.where((f) => _selectedIds.contains(f.id)).toList();

    for (var item in selectedItems) {
      final newPath = _resolveCollisionPath(targetDir, item.name);
      if (newPath == null) continue;

      try {
        await item.entity.rename(newPath);
        _allFiles.removeWhere((f) => f.id == item.id);
        _allFiles.add(_updateItemPath(item, newPath));
      } catch (e) {
        debugPrint("Move batch error: $e");
      }
    }
    _selectedIds.clear();
    _applyFilters();
  }

  /// Extract an archive to the current directory. Returns count of extracted files.
  Future<int> extractArchive(FileItem archiveItem) async {
    final targetDir = Directory(_currentPath);
    if (!targetDir.existsSync()) throw Exception("Target directory does not exist");

    final bytes = await File(archiveItem.entity.path).readAsBytes();
    final archive = ZipDecoder().decodeBytes(bytes);




    int count = 0;
    for (final file in archive.files) {
      if (file.isFile) {
        final data = file.content as List<int>;
        final filePath = "${targetDir.path}${Platform.pathSeparator}${file.name}";
        final parentPath = filePath.split(Platform.pathSeparator);
        if (parentPath.length > 1) {
          final parentDir = Directory(parentPath.sublist(0, parentPath.length - 1).join(Platform.pathSeparator));
          if (!await parentDir.exists()) {
            await parentDir.create(recursive: true);
          }
        }
        final outFile = File(filePath);
        await outFile.writeAsBytes(data);
        count++;
      }
    }

    _allFiles.removeWhere((f) => f.id == archiveItem.id);
    _applyFilters();
    return count;
  }

  Future<void> renameBatch(String newName) async {
    if (_selectedIds.isEmpty) return;
    final selectedItems = _filteredFiles.where((f) => _selectedIds.contains(f.id)).toList();

    for (var item in selectedItems) {
      final oldPath = item.entity.path;
      final newPath = _buildPath(item, newName);

      if (newPath == oldPath) continue;

      try {
        if (await File(newPath).exists()) {
          throw Exception("File already exists");
        }
        await item.entity.rename(newPath);
        _allFiles.removeWhere((f) => f.id == oldPath);
        _allFiles.add(_updateItemPath(item, newPath));
      } catch (e) {
        debugPrint("Batch rename error: $e");
      }
    }
    _selectedIds.clear();
    _applyFilters();
  }

  /// Create a new folder in the current directory.
  Future<FileItem> createFolder(String name) async {
    final targetDir = Directory(_currentPath);
    final newPath = "${targetDir.path}${Platform.pathSeparator}$name";
    final newDir = Directory(newPath);
    await newDir.create(recursive: false);
    final item = FileItem(
      id: newPath,
      entity: newDir,
      name: name,
      size: 0,
      lastModified: DateTime.now(),
      isDirectory: true,
      fileType: FileType.folder,
    );
    _allFiles.add(item);
    _applyFilters();
    return item;
  }

  /// Sum file sizes grouped by FileType for the current directory listing.
  Map<FileType, int> getStorageUsage() {
    final usage = <FileType, int>{};
    for (final item in _filteredFiles) {
      if (item.isDirectory) continue;
      final ft = item.fileType;
      usage[ft] = (usage[ft] ?? 0) + item.size;
    }
    return usage;
  }

  /// Extract collision resolution to avoid duplication between paste() and moveBatch().
  String? _resolveCollisionPath(Directory targetDir, String originalName) {
    String newName = originalName;
    String newPath = "${targetDir.path}${Platform.pathSeparator}$originalName";

    final nameParts = newName.split('.');
    final ext = nameParts.length > 1 ? '.${nameParts.sublist(1).join(".")}' : '';
    final baseName = nameParts.sublist(0, nameParts.length - 1).join('.');

    int counter = 1;
    while (File(newPath).existsSync() || Directory(newPath).existsSync()) {
      newName = "${baseName}_$counter$ext";
      newPath = "${targetDir.path}${Platform.pathSeparator}$newName";
      counter++;
    }
    return newPath;
  }

  /// Build a full path from a FileItem and a new name.
  String _buildPath(FileItem item, String name) {
    final pathParts = item.entity.path.split(Platform.pathSeparator);
    final parentDir = pathParts.sublist(0, pathParts.length - 1).join(Platform.pathSeparator);
    return parentDir + Platform.pathSeparator + name;
  }

  /// Create an updated FileItem after a rename/move, using the new path as entity.
  FileItem _updateItemPath(FileItem item, String newPath) {
    return FileItem(
      id: newPath,
      entity: item.isDirectory ? Directory(newPath) : File(newPath),
      name: newPath.split(Platform.pathSeparator).last,
      size: item.size,
      lastModified: item.lastModified,
      isDirectory: item.isDirectory,
      fileType: item.isDirectory ? FileType.folder : item.fileType,
      mediaPath: item.isDirectory ? null : newPath,
    );
  }

  void _applyFilters() {
    List<FileItem> filtered = _allFiles.where((item) {
      final name = item.name;
      if (!_showHidden && name.startsWith('.')) return false;
      return name.toLowerCase().contains(_searchQuery.toLowerCase());
    }).toList();

    switch (_currentSort) {
      case SortOption.name:
        filtered.sort((a, b) => a.name.compareTo(b.name));
        break;
      case SortOption.size:
        filtered.sort((a, b) => a.size.compareTo(b.size));
        break;
      case SortOption.date:
        filtered.sort((a, b) => b.lastModified.compareTo(a.lastModified));
        break;
    }

    _filteredFiles = filtered;
  }
}
