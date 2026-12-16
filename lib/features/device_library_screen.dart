import 'dart:async';
import 'dart:typed_data';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../core/format.dart';
import '../core/providers.dart';
import '../services/android_bridge.dart';
import 'granted_folder_screen.dart';

class DeviceLibraryScreen extends ConsumerStatefulWidget {
  const DeviceLibraryScreen({super.key, this.initialCategory = 'photos', this.onDone});
  final String initialCategory;
  final VoidCallback? onDone;
  @override
  ConsumerState<DeviceLibraryScreen> createState() => _DeviceLibraryScreenState();
}

class _DeviceLibraryScreenState extends ConsumerState<DeviceLibraryScreen> with WidgetsBindingObserver {
  static const categories = ['photos','videos','music','apps','documents','other','received'];
  static const labels = ['Photos','Videos','Music','Apps','Documents','Other','Received'];
  static const icons = [Icons.photo_library_outlined,Icons.video_library_outlined,Icons.music_note_outlined,Icons.apps,Icons.description_outlined,Icons.folder_outlined,Icons.download_rounded];
  int tab = 0;
  int generation = 0;
  bool loading = true, more = false;
  String access = 'full', search = '', sort = 'recent';
  String? error;
  final entries = <LibraryEntry>[];
  final thumbnails = <String, Future<Uint8List?>>{};
  final searchController = TextEditingController();
  Timer? searchTimer;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    final requested = categories.indexOf(widget.initialCategory);
    tab = requested < 0 ? 0 : requested;
    Future.microtask(() => load());
  }
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    searchTimer?.cancel();
    searchController.dispose();
    super.dispose();
  }
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) { load(); }
  }
  void searchChanged(String value) {
    searchTimer?.cancel();
    generation++;
    setState(() { search = value; entries.clear(); more = false; loading = true; error = null; });
    searchTimer = Timer(const Duration(milliseconds: 250), () { if (mounted) { load(); } });
  }
  Future<void> load({bool append = false}) async {
    if (!mounted || append && loading) { return; }
    final token = ++generation;
    final category = categories[tab];
    setState(() { loading = true; error = null; if (!append) { entries.clear(); thumbnails.clear(); more = false; } });
    try {
      final page = await ref.read(androidBridgeProvider).listLibrary(category, entries.length, search: search, sort: sort).timeout(const Duration(seconds: 15));
      if (!mounted || token != generation) { return; }
      setState(() { access = page.access; entries.addAll(page.entries); more = page.more; loading = false; });
    } catch (_) {
      if (!mounted || token != generation) { return; }
      setState(() { error = 'Library unavailable. Check access and try again.'; loading = false; });
    }
  }
  Future<void> requestAccess() async {
    try {
      await ref.read(androidBridgeProvider).requestLibraryAccess(categories[tab]);
    } catch (_) {
      if (mounted) { ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Permission request unavailable. Check Android app settings.'))); }
    }
    if (mounted) { await load(); }
  }
  Widget thumbnail(LibraryEntry item) {
    final icon = Icon(icons[tab], size: 30);
    if (tab != 0 && tab != 1 && tab != 3) { return icon; }
    if (!thumbnails.containsKey(item.file.uri) && thumbnails.length >= 256) {
      thumbnails.remove(thumbnails.keys.first);
    }
    return FutureBuilder<Uint8List?>(
      future: thumbnails.putIfAbsent(item.file.uri, () => ref.read(androidBridgeProvider).thumbnail(item.file.uri)),
      builder: (context, snapshot) {
        final bytes = snapshot.data;
        if (bytes == null) { return icon; }
        return Image.memory(bytes, fit: BoxFit.cover, cacheWidth: 160, errorBuilder: (_, _, _) => icon);
      },
    );
  }
  void choose(LibraryEntry item) {
    if (!ref.read(selectionProvider.notifier).toggle(item.file)) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Select up to 128 files per batch.')));
    }
  }
  @override
  Widget build(BuildContext context) {
    final selected = ref.watch(selectionProvider).asData?.value ?? [];
    final selectedUris = selected.map((item) => item.uri).toSet();
    final bytes = selected.fold<int>(0, (sum, file) => sum + (file.bytes ?? 0));
    final visible = entries;
    final allLoadedSelected = visible.isNotEmpty && visible.every((item) => selectedUris.contains(item.file.uri));
    final unknown = selected.any((file) => file.bytes == null);
    final visual = tab == 0 || tab == 1;
    return Scaffold(
      appBar: AppBar(title: const Text('Select files'), actions: [
        IconButton(tooltip: 'Refresh library', onPressed: () => load(), icon: const Icon(Icons.refresh)),
      ]),
      body: SafeArea(child: Column(children: [
        SingleChildScrollView(scrollDirection: Axis.horizontal, padding: const EdgeInsets.symmetric(horizontal: 12), child: Row(children: [
          for (var i = 0; i < labels.length; i++) Padding(padding: const EdgeInsets.only(right: 6), child: ChoiceChip(
            avatar: Icon(icons[i], size: 18), label: Text(labels[i]), selected: tab == i,
            onSelected: (_) { if (tab != i) { searchTimer?.cancel(); setState(() { tab = i; search = ''; searchController.clear(); }); load(); } },
          )),
        ])),
        Padding(padding: const EdgeInsets.all(12), child: TextField(controller: searchController, onChanged: searchChanged, maxLength: 120,
          decoration: const InputDecoration(prefixIcon: Icon(Icons.search), hintText: 'Search this category', counterText: '', border: OutlineInputBorder()))),
        Padding(padding: const EdgeInsets.symmetric(horizontal: 12), child: Row(children: [
          Expanded(child: Text(loading ? 'Loading…' : '${entries.length}${more ? '+' : ''} files', style: Theme.of(context).textTheme.labelMedium)),
          TextButton(onPressed: loading || selected.isNotEmpty && ref.watch(selectionProvider).isLoading || entries.isEmpty ? null : () {
            final controller = ref.read(selectionProvider.notifier);
            if (allLoadedSelected) { controller.removeMany(visible.map((item) => item.file)); }
            else if (!controller.addMany(visible.map((item) => item.file))) {
              ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Up to 128 files per batch; selection limit reached.')));
            }
          }, child: Text(allLoadedSelected ? 'Deselect loaded' : 'Select loaded')),
          PopupMenuButton<String>(tooltip: 'Sort files', icon: const Icon(Icons.sort_rounded), initialValue: sort,
            onSelected: (value) { if (value != sort) { setState(() => sort = value); load(); } },
            itemBuilder: (_) => const [
              PopupMenuItem(value:'recent', child: Text('Most recent')),
              PopupMenuItem(value:'name', child: Text('Name A–Z')),
              PopupMenuItem(value:'size', child: Text('Largest first')),
            ]),
        ])),
        if (tab == 3) const Padding(padding: EdgeInsets.symmetric(horizontal: 16), child: Text('Share standalone APKs or complete .apks archives (up to 1 GB). Split archives need a compatible installer; private app data is never shared.')),
        if (tab == 4 || tab == 5) Padding(padding: const EdgeInsets.symmetric(horizontal: 16), child: Column(children: [
          const Text('Browse downloads or grant a folder once to browse its contents inside FlashLink.'),
          TextButton(onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const GrantedFolderScreen())), child: const Text('Browse granted folder')),
          TextButton(onPressed: () async {
            final message = await ref.read(selectionProvider.notifier).pick();
            if (context.mounted && message != null) { ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message))); }
          }, child: const Text('Browse other documents')),
        ])),
        if (tab == 6) const Padding(padding: EdgeInsets.symmetric(horizontal: 16),child: Text('Files in Download/FlashLink. Select to share again.')),
        if (access == 'partial') TextButton(onPressed: requestAccess, child: const Text('Manage selected photos and videos')),
        Expanded(child: access == 'denied' && !loading ? Center(child: Column(mainAxisSize: MainAxisSize.min, children: [
          const Padding(padding: EdgeInsets.all(16), child: Text('Allow access to display this library. You choose what to share.', textAlign: TextAlign.center)),
          FilledButton(onPressed: requestAccess, child: const Text('Allow library access')),
        ])) : error != null ? Center(child: TextButton(onPressed: () => load(), child: Text(error!))) : loading && entries.isEmpty ? const Center(child: CircularProgressIndicator()) :
        visible.isEmpty && !more ? const Center(child: Text('No matching files available')) :
        NotificationListener<ScrollNotification>(
          onNotification: (notification) {
            if (notification.metrics.extentAfter < 200 && more && !loading) {
              WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted && more && !loading) { load(append: true); } });
            }
            return false;
          },
          child: visual ? GridView.builder(
            padding: const EdgeInsets.all(12), gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(maxCrossAxisExtent: 150, mainAxisSpacing: 8, crossAxisSpacing: 8, childAspectRatio: .82),
            itemCount: visible.length + (more ? 1 : 0),
            itemBuilder: (context, index) {
              if (index == visible.length) { return Center(child: TextButton(onPressed: loading ? null : () => load(append: true), child: const Text('Load more'))); }
              final item = visible[index]; final checked = selectedUris.contains(item.file.uri);
              return InkWell(onTap: () => choose(item), child: Card(clipBehavior: Clip.antiAlias, child: Column(children: [
                Expanded(child: Stack(fit: StackFit.expand, children: [
                  Center(child: thumbnail(item)),
                  Positioned(top: 3, right: 3, child: Checkbox(value: checked, onChanged: (_) => choose(item))),
                ])),
                Padding(padding: const EdgeInsets.all(5), child: Text(item.label, maxLines: 1, overflow: TextOverflow.ellipsis)),
              ])));
            },
          ) : ListView.builder(
            itemCount: visible.length + (more ? 1 : 0),
            itemBuilder: (context, index) {
              if (index == visible.length) { return Center(child: TextButton(onPressed: loading ? null : () => load(append: true), child: const Text('Load more'))); }
              final item = visible[index];
              return ListTile(onTap: () => choose(item), leading: SizedBox(width: 44, height: 44, child: thumbnail(item)),
                title: Text(item.label, maxLines: 2, overflow: TextOverflow.ellipsis),
                subtitle: Text(item.file.bytes == null ? 'Size unavailable' : formatBytes(item.file.bytes!)),
                trailing: Checkbox(value: selectedUris.contains(item.file.uri), onChanged: (_) => choose(item)));
            },
          ),
        )),
        Material(elevation: 4, color: Theme.of(context).colorScheme.surface, child: Padding(
          padding: const EdgeInsets.fromLTRB(16,10,16,12), child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Row(children: [
              Expanded(child: Text('${selected.length} selected · ${formatBytes(bytes)}${unknown ? ' + unknown' : ''}', style: Theme.of(context).textTheme.titleSmall)),
              TextButton(onPressed: selected.isEmpty ? null : ref.read(selectionProvider.notifier).clear, child: const Text('Clear')),
            ]),
            FilledButton.icon(onPressed: widget.onDone ?? () => Navigator.pop(context),icon: const Icon(Icons.arrow_forward_rounded), label: const Text('Done')),
          ]),
        )),
      ])),
    );
  }
}
