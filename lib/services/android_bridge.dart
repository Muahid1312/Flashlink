import 'dart:typed_data';
import 'package:flutter/services.dart' show MethodChannel;
import '../domain/models.dart';

/// Versioned contract shared with FlashLinkBridge.kt. No discovery is started.
class AndroidBridge {
  static const _methods = MethodChannel('app.flashlink/native.v1');

  Future<List<SharedFile>?> pickFiles() async {
    final result = await _methods.invokeListMethod<Object?>('pickFiles');
    if (result == null) { return null; } // User cancelled; preserve prior selection.
    return result.map((item) {
      final map = Map<Object?, Object?>.from(item! as Map);
      return SharedFile(uri: map['uri']! as String, name: map['name']! as String,
        bytes: map['bytes'] as int?, mimeType: map['mimeType'] as String?);
    }).toList();
  }

  Future<LibraryPage> listLibrary(String category, int offset, {String search = '', String sort = 'recent'}) async {
    final result = await _methods.invokeMapMethod<String, Object?>('listLibrary', {'category': category, 'offset': offset, 'search': search, 'sort': sort});
    if (result == null) { throw StateError('Library unavailable'); }
    return LibraryPage(
      access: result['access'] as String,
      more: result['more'] == true,
      entries: (result['items'] as List).map((item) {
        final map = Map<Object?, Object?>.from(item as Map);
        return LibraryEntry(
          file: SharedFile(uri: map['uri'] as String, name: map['name'] as String, bytes: map['bytes'] as int?, mimeType: map['mimeType'] as String?),
          label: map['label'] as String? ?? map['name'] as String,
        );
      }).toList(),
    );
  }

  Future<bool> chooseLibraryFolder() async => await _methods.invokeMethod<bool>('chooseLibraryFolder') ?? false;
  Future<GrantedFolderPage> listGrantedFolder(String? uri, int offset) async {
    final result = await _methods.invokeMapMethod<String,Object?>('listGrantedFolder', {'uri':uri,'offset':offset});
    if (result == null) { throw StateError('Folder unavailable'); }
    return GrantedFolderPage(granted: result['granted'] == true, more: result['more'] == true, entries: (result['items'] as List).map((row) {
      final map = row as Map;
      return GrantedFolderEntry(file: SharedFile(uri: map['uri'] as String,name: map['name'] as String,bytes: map['bytes'] as int?,mimeType: map['mimeType'] as String?), folder: map['folder'] == true);
    }).toList());
  }

  Future<String?> requestLibraryAccess(String category) => _methods.invokeMethod<String>('requestLibraryAccess', {'category': category});
  Future<Uint8List?> thumbnail(String uri) => _methods.invokeMethod<Uint8List>('libraryThumbnail', {'uri': uri});

  Future<StorageInfo> storageInfo() async {
    final map = await _methods.invokeMapMethod<String, Object?>('storageInfo');
    if (map == null) { throw StateError('Storage information unavailable'); }
    return StorageInfo(available: map['available']! as int, total: map['total']! as int);
  }
}

class LibraryEntry {
  const LibraryEntry({required this.file, required this.label});
  final SharedFile file;
  final String label;
}
class LibraryPage {
  const LibraryPage({required this.access, required this.more, required this.entries});
  final String access;
  final bool more;
  final List<LibraryEntry> entries;
}

class GrantedFolderEntry {
  const GrantedFolderEntry({required this.file, required this.folder});
  final SharedFile file;
  final bool folder;
}
class GrantedFolderPage {
  const GrantedFolderPage({required this.granted, required this.more, required this.entries});
  final bool granted;
  final bool more;
  final List<GrantedFolderEntry> entries;
}
