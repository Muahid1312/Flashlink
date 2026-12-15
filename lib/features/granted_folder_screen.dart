import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../core/providers.dart';
import '../core/format.dart';
import '../services/android_bridge.dart';

class GrantedFolderScreen extends ConsumerStatefulWidget {
  const GrantedFolderScreen({super.key});
  @override
  ConsumerState<GrantedFolderScreen> createState() => _GrantedFolderScreenState();
}
class _GrantedFolderScreenState extends ConsumerState<GrantedFolderScreen> {
  final trail = <GrantedFolderEntry>[];
  final entries = <GrantedFolderEntry>[];
  bool loading = true, granted = false, more = false;
  String? error;
  int generation = 0;
  @override
  void initState() { super.initState(); Future.microtask(() => load()); }
  Future<void> load({bool append = false}) async {
    if (!mounted || append && loading) { return; }
    final token = ++generation;
    setState(() { loading = true; error = null; if (!append) { entries.clear(); more = false; } });
    try {
      final page = await ref.read(androidBridgeProvider).listGrantedFolder(trail.isEmpty ? null : trail.last.file.uri,entries.length).timeout(const Duration(seconds: 15));
      if (!mounted || token != generation) { return; }
      setState(() { granted = page.granted; entries.addAll(page.entries); more = page.more; loading = false; });
    } catch (_) {
      if (mounted && token == generation) { setState(() { loading = false; error = 'Folder unavailable. Grant access again or retry.'; }); }
    }
  }
  Future<void> grant() async {
    try {
      if (await ref.read(androidBridgeProvider).chooseLibraryFolder() && mounted) { trail.clear(); await load(); }
    } catch (_) {
      if (mounted) { setState(() => error = 'Folder access was not granted.'); }
    }
  }
  @override
  Widget build(BuildContext context) {
    final selected = ref.watch(selectionProvider).asData?.value ?? [];
    final uris = selected.map((file) => file.uri).toSet();
    return Scaffold(appBar: AppBar(title: Text(trail.isEmpty ? 'Granted folder' : trail.last.file.name),actions:[
      IconButton(tooltip:'Grant another folder',onPressed:loading ? null : grant,icon:const Icon(Icons.create_new_folder_outlined)),
    ]),body:SafeArea(child:Column(children:[
      if (trail.isNotEmpty) TextButton.icon(onPressed:loading ? null : () { trail.removeLast(); load(); },icon:const Icon(Icons.arrow_upward),label:const Text('Parent folder')),
      Expanded(child: loading && entries.isEmpty ? const Center(child:CircularProgressIndicator()) : error != null ? Center(child:Column(mainAxisSize:MainAxisSize.min,children:[
        Text(error!),TextButton(onPressed:() => load(),child:const Text('Retry')),TextButton(onPressed:grant,child:const Text('Grant folder access')),
      ])) : !granted ? Center(child:Column(mainAxisSize:MainAxisSize.min,children:[
        const Padding(padding:EdgeInsets.all(16),child:Text('Grant read access once. Browse the folder and its subfolders in FlashLink.',textAlign:TextAlign.center)),
        FilledButton(onPressed:grant,child:const Text('Grant folder access')),
      ])) : entries.isEmpty ? const Center(child:Text('Empty folder')) : ListView.builder(
        itemCount:entries.length + (more ? 1 : 0),
        itemBuilder:(context,index) {
          if (index == entries.length) { return TextButton(onPressed:loading ? null : () => load(append:true),child:const Text('Load more')); }
          final entry = entries[index];
          void toggle() {
            if (!ref.read(selectionProvider.notifier).toggle(entry.file)) { ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('Select up to 128 files per batch.'))); }
          }
          return ListTile(leading:Icon(entry.folder ? Icons.folder_outlined : Icons.insert_drive_file_outlined),title:Text(entry.file.name),
            subtitle:entry.folder || entry.file.bytes == null ? null : Text(formatBytes(entry.file.bytes!)),
            trailing:entry.folder ? const Icon(Icons.chevron_right) : Checkbox(value:uris.contains(entry.file.uri),onChanged:(_) => toggle()),
            onTap:entry.folder ? () { trail.add(entry); load(); } : toggle);
        },
      )),
      Padding(padding:const EdgeInsets.all(12),child:Row(children:[
        Expanded(child:Text('${selected.length} selected')),
        FilledButton(onPressed:() => Navigator.pop(context),child:const Text('Done')),
      ])),
    ])));
  }
}
