import 'dart:io';

enum FileType {
  folder,
  image,
  video,
  audio,
  document,
  archive,
  apk,
  other,
}

class FileItem {
  final String id;
  final FileSystemEntity entity;
  final String name;
  final int size;
  final DateTime lastModified;
  final bool isDirectory;
  final FileType fileType;
  final String? mediaPath;
  final double? width;
  final double? height;

  FileItem({
    required this.id,
    required this.entity,
    required this.name,
    required this.size,
    required this.lastModified,
    required this.isDirectory,
    required this.fileType,
    this.mediaPath,
    this.width,
    this.height,
  });

  factory FileItem.fromEntity(FileSystemEntity entity) {
    final isDir = entity is Directory;
    final name = entity.path.split(Platform.pathSeparator).last;

    int size = 0;
    DateTime lastModified = DateTime.now();
    FileType fileType = FileType.other;

    if (!isDir) {
      final file = entity as File;
      size = file.lengthSync();
      lastModified = file.lastModifiedSync();
      fileType = _detectFileType(name);
    } else {
      lastModified = DateTime.now();
      fileType = FileType.folder;
    }

    return FileItem(
      id: entity.path,
      entity: entity,
      name: name,
      size: size,
      lastModified: lastModified,
      isDirectory: isDir,
      fileType: fileType,
      mediaPath: isDir ? null : entity.path,
    );
  }

  static FileType _detectFileType(String name) {
    final dotIndex = name.lastIndexOf('.');
    if (dotIndex <= 0) return FileType.other;

    final ext = name.substring(dotIndex + 1).toLowerCase();

    if (_kImageExtensions.contains(ext)) return FileType.image;
    if (_kVideoExtensions.contains(ext)) return FileType.video;
    if (_kAudioExtensions.contains(ext)) return FileType.audio;
    if (_kDocumentExtensions.contains(ext)) return FileType.document;
    if (_kArchiveExtensions.contains(ext)) return FileType.archive;
    if (ext == 'apk') return FileType.apk;

    return FileType.other;
  }

  static const Set<String> _kImageExtensions = {
    'jpg', 'jpeg', 'png', 'gif', 'bmp', 'webp',
  };
  static const Set<String> _kVideoExtensions = {
    'mp4', 'mov', 'avi', 'mkv', 'flv',
  };
  static const Set<String> _kAudioExtensions = {
    'mp3', 'wav', 'flac', 'aac',
  };
  static const Set<String> _kDocumentExtensions = {
    'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt', 'csv',
  };
  static const Set<String> _kArchiveExtensions = {
    'zip', 'rar', '7z', 'tar', 'gz',
  };
}
