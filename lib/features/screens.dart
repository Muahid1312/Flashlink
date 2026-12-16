import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import '../core/format.dart';
import '../core/providers.dart';
import '../core/theme.dart';
import '../domain/models.dart';
import '../shared/widgets.dart';
import 'connection_widgets.dart';
import 'transfer_widgets.dart';
import '../services/transfer.dart';
import '../services/connection.dart';
import '../services/local_network.dart';
import 'local_connection_panel.dart';
import 'device_library_screen.dart';

class HomeScreen extends ConsumerWidget {
  const HomeScreen({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final transfer = ref.watch(transferProvider);
    return PageBody(children: [
      Padding(padding: const EdgeInsets.symmetric(vertical: 18), child: Row(children: [
        Container(padding: const EdgeInsets.all(10), decoration: BoxDecoration(
          gradient: const LinearGradient(colors: [Neon.primary, Color(0xFF00AFAE)]), borderRadius: BorderRadius.circular(14)),
          child: const Icon(Icons.bolt_rounded, color: Colors.white, size: 26)),
        const SizedBox(width: 12),
        Expanded(child: Text('FlashLink', style: theme.textTheme.titleLarge)),
        IconButton(tooltip: 'Performance diagnostics',onPressed: () => context.push('/diagnostics'),icon: const Icon(Icons.speed_rounded)),
      ])),
      const SizedBox(height: 12),
      Text('Share anything.', style: theme.textTheme.headlineMedium),
      const SizedBox(height: 6),
      Text('Offline sharing · no internet needed', style: TextStyle(color: theme.colorScheme.onSurfaceVariant)),
      const SizedBox(height: 20),
      if(transfer.active || transfer.incoming) ...[
        Panel(child: InkWell(onTap: () => context.push('/transfer'), child: Column(crossAxisAlignment: CrossAxisAlignment.stretch,children:[
          Row(children:[const Icon(Icons.swap_vert_rounded),const SizedBox(width:8),Expanded(child:Text(transfer.label,style:theme.textTheme.titleMedium)),const Icon(Icons.chevron_right)]),
          const SizedBox(height:8),LinearProgressIndicator(value:transfer.total > 0 ? transfer.fraction : null),
          const SizedBox(height:8),Text('${formatBytes(transfer.bytes)} / ${formatBytes(transfer.total)}'),
        ]))),
        const SizedBox(height:12),
      ],
      Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Expanded(child: _ActionCard(title: 'SEND', subtitle: 'Select files', icon: Icons.north_east_rounded,
          primary: true, onTap: () => context.push('/library'))),
        const SizedBox(width: 12),
        Expanded(child: _ActionCard(title: 'RECEIVE', subtitle: 'Find senders', icon: Icons.south_west_rounded,
          onTap: () => context.push('/receive?start=1'))),
      ]),
      SectionTitle('Browse files'),
      Panel(padding: const EdgeInsets.all(12), child: LayoutBuilder(builder: (context, constraints) {
        const categories = [
          ('Photos', 'photos', Icons.photo_library_outlined, Color(0xFF168F70)),
          ('Videos', 'videos', Icons.video_library_outlined, Color(0xFFD14671)),
          ('Apps', 'apps', Icons.apps_rounded, Color(0xFF176AE5)),
          ('Music', 'music', Icons.music_note_rounded, Color(0xFF8355D8)),
          ('Documents', 'documents', Icons.description_outlined, Color(0xFFB86C16)),
          ('Other', 'other', Icons.folder_outlined, Color(0xFF526B84)),
        ];
        final columns = constraints.maxWidth >= 440 ? 6 : 3;
        final width = (constraints.maxWidth - (columns - 1) * 8) / columns;
        return Wrap(spacing: 8, runSpacing: 8, children: [
          for (final category in categories) SizedBox(width: width, child: InkWell(
            borderRadius: BorderRadius.circular(12),
            onTap: () => context.push('/library?category=${category.$2}'),
            child: Padding(padding: const EdgeInsets.symmetric(vertical: 12, horizontal: 2), child: Column(children: [
              Container(width:48,height:48,decoration:BoxDecoration(color:category.$4.withValues(alpha:.13),borderRadius:BorderRadius.circular(14)),child:Icon(category.$3,color:category.$4,size:26)),
              const SizedBox(height: 6),
              Text(category.$1, textAlign: TextAlign.center, style: theme.textTheme.labelMedium, maxLines: 2, overflow: TextOverflow.ellipsis),
            ])),
          )),
        ]);
      })),
      const SizedBox(height: 20),
      StatusPill(label: ref.watch(transferProvider).secure ? 'Connected · encrypted' : ref.watch(localProvider).listening ? 'Receiver listening' : 'Not connected'),
      TextButton.icon(onPressed: () => context.push('/library?category=received'),icon: const Icon(Icons.download_rounded),label: const Text('Browse received files')),
      SectionTitle('Recent transfers', trailing: TextButton(onPressed: () => context.go('/history'), child: const Text('View all'))),
      const HistoryContent(compact: true),
    ]);
  }
}

class _ActionCard extends StatelessWidget {
  const _ActionCard({required this.title, required this.subtitle, required this.icon, required this.onTap, this.primary = false});
  final String title;
  final String subtitle;
  final IconData icon;
  final VoidCallback onTap;
  final bool primary;
  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final foreground = primary ? Colors.white : scheme.onSurface;
    return Material(color: Colors.transparent, child: Ink(
      decoration: BoxDecoration(borderRadius: BorderRadius.circular(24),
        gradient: primary ? const LinearGradient(begin: Alignment.topLeft, end: Alignment.bottomRight,
          colors: [Color(0xFF176AE5), Color(0xFF1259CE)]) : null,
        color: primary ? null : scheme.surface,
        border: Border.all(color: primary ? Colors.white.withValues(alpha: 0.16) : scheme.outlineVariant)),
      child: InkWell(onTap: onTap, borderRadius: BorderRadius.circular(24),
        child: Padding(padding: const EdgeInsets.all(16), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Icon(icon, color: primary ? Colors.white : scheme.secondary, size: 30),
          const SizedBox(height: 16),
          Text(title, style: Theme.of(context).textTheme.titleMedium?.copyWith(color: foreground)),
          const SizedBox(height: 6),
          Text(subtitle, style: TextStyle(color: primary ? Colors.white.withValues(alpha: 0.85) : scheme.onSurfaceVariant, fontSize: 12)),
        ])),
      ),
    ));
  }
}

class SendScreen extends ConsumerWidget {
  const SendScreen({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final selected = ref.watch(selectionProvider);
    final files = selected.asData?.value ?? <SharedFile>[];
    final knownBytes = files.fold<int>(0, (total, file) => total + (file.bytes ?? 0));
    final unknown = files.any((file) => file.bytes == null);
    return Scaffold(appBar: AppBar(title: const Text('Send files')), body: SafeArea(child: PageBody(children: [
      Text('Choose. Connect. Send.', style: Theme.of(context).textTheme.headlineLarge),
      const SizedBox(height: 12),
      Text('Select photos, videos, music, apps and documents in FlashLink.', style: TextStyle(color: Theme.of(context).colorScheme.onSurfaceVariant)),
      const SizedBox(height: 24),
      Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        const Icon(Icons.add_to_photos_outlined, size: 44, color: Neon.secondary),
        const SizedBox(height: 18),
        FilledButton.icon(onPressed: selected.isLoading || ref.watch(transferProvider).active ? null : () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const DeviceLibraryScreen())),
          icon: const Icon(Icons.grid_view_rounded), label: const Text('Browse device library')),
        const SizedBox(height: 8),
        OutlinedButton.icon(onPressed: selected.isLoading || ref.watch(transferProvider).active ? null : () async {
          final error = await ref.read(selectionProvider.notifier).pick();
          if (context.mounted && error != null) { ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(error))); }
        }, icon: const Icon(Icons.add_rounded), label: Text(selected.isLoading ? 'Opening picker…' : 'Choose files')),
        const SizedBox(height: 10),
        const Text('Choose files opens the optional system document picker for files Android does not expose in the library.', textAlign: TextAlign.center),
      ])),
      SectionTitle('Selection', trailing: files.isEmpty ? null : TextButton(onPressed: ref.read(selectionProvider.notifier).clear, child: const Text('Clear'))),
      if (files.isEmpty) const EmptyPanel(icon: Icons.file_copy_outlined, title: 'Your selection starts here', message: 'Files you choose will appear here. Nothing is sent automatically.')
      else Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text('${files.length} selected · ${formatBytes(knownBytes)}${unknown ? ' + unknown size' : ''}', style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 12),
        for (final file in files) ListTile(contentPadding: EdgeInsets.zero,
          leading: const Icon(Icons.insert_drive_file_outlined), title: Text(file.name, maxLines: 2, overflow: TextOverflow.ellipsis),
          subtitle: Text(file.bytes == null ? 'Size unavailable' : formatBytes(file.bytes!)),
          trailing: IconButton(tooltip: 'Remove ${file.name}', onPressed: ref.watch(transferProvider).active ? null : () => ref.read(selectionProvider.notifier).toggle(file), icon: const Icon(Icons.close_rounded))),
      ])),
      const SectionTitle('Destination'),
      if (ref.watch(effectiveConnectionMethodProvider) == ConnectionMethod.localWifi) LocalConnectionPanel(autoDiscover: files.isNotEmpty) else const ConnectionPanel(),
      const SizedBox(height: 24),
      if (ref.watch(effectiveConnectionMethodProvider) != ConnectionMethod.localWifi) const TransferControls(),
      const SizedBox(height:12),
      FilledButton(onPressed:files.isEmpty || !ref.watch(transferProvider).secure || ref.watch(transferProvider).active ? null :
        () async { await ref.read(transferProvider.notifier).send(files); if(context.mounted) { context.push('/transfer'); } },child:const Text('Send selected files')),
      TextButton(onPressed: () => context.push('/transfer'), child: const Text('View transfer screen')),
      const PhaseNotice(message: 'The authenticated receiver must approve the exact manifest before file bytes are sent. Pause retains private checkpoints.'),
    ])));
  }
}

class ReceiveScreen extends ConsumerWidget {
  const ReceiveScreen({super.key,this.autoStart = false});
  final bool autoStart;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Scaffold(
    appBar: AppBar(title: const Text('Receive files')),
    body: SafeArea(child: PageBody(children: [
      const SizedBox(height: 16),
      Text('Receive files securely.', style: Theme.of(context).textTheme.headlineLarge),
      const SizedBox(height: 28),
      const SizedBox(height: 24),
      Text(ref.watch(settingsProvider).deviceName, textAlign: TextAlign.center, style: Theme.of(context).textTheme.titleLarge),
      const SizedBox(height: 12),
      if (ref.watch(effectiveConnectionMethodProvider) == ConnectionMethod.localWifi) ...[
        LocalConnectionPanel(receiving: true, autoHost:autoStart),
        const SizedBox(height: 16),
        const TransferControls(receiving: true),
      ] else ...[
        const TransferControls(receiving: true),
        const SizedBox(height: 16),
        const ConnectionPanel(receiving: true),
      ],
    ])),
  );
}

class HistoryScreen extends ConsumerStatefulWidget {
  const HistoryScreen({super.key});
  @override
  ConsumerState<HistoryScreen> createState() => _HistoryScreenState();
}
class _HistoryScreenState extends ConsumerState<HistoryScreen> {
  String query = '';
  String filter = 'all';
  @override
  Widget build(BuildContext context) => PageBody(children: [
    const SizedBox(height: 20), Text('Transfer history', style: Theme.of(context).textTheme.headlineLarge),
    const SizedBox(height: 10),
    Text('Manage sent, received and unfinished transfers.', style: TextStyle(color: Theme.of(context).colorScheme.onSurfaceVariant)),
    const SizedBox(height: 16),
    TextField(onChanged:(value) => setState(() => query = value),decoration:const InputDecoration(prefixIcon:Icon(Icons.search),hintText:'Search transfer history')),
    const SizedBox(height:8),
    Wrap(spacing:8,children:[
      for(final entry in const [('all','All'),('sent','Sent'),('received','Received'),('unfinished','Unfinished')])
        ChoiceChip(label:Text(entry.$2),selected:filter == entry.$1,onSelected:(_) => setState(() => filter = entry.$1)),
    ]),
    const SizedBox(height: 12),
    if(ref.watch(transferProvider).data['message'] != null) Text(ref.watch(transferProvider).data['message'].toString()),
    HistoryContent(query:query,filter:filter),
    const PhaseNotice(message: 'Actual outcomes are stored only on this device. Resume uses validated checkpoints. Reconnect and authenticate the original peer before resuming from the sending phone.'),
  ]);
}

class HistoryContent extends ConsumerWidget {
  const HistoryContent({super.key, this.compact = false,this.query = '',this.filter = 'all'});
  final bool compact;
  final String query, filter;
  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(historyProvider).when(
    loading: () => const Center(child: Padding(padding: EdgeInsets.all(24), child: CircularProgressIndicator())),
    error: (error, stack) => Panel(child: Column(children: [
      const Text('Transfer history could not be loaded.'),
      TextButton(onPressed: () => ref.invalidate(historyProvider), child: const Text('Retry')),
    ])),
    data: (records) {
      if (records.isEmpty) { return const EmptyPanel(icon: Icons.history_rounded, title: 'A fresh start', message: 'No transfers yet. Actual transfer outcomes will live here.'); }
      final filtered = records.where((record) =>
        (filter == 'all' || filter == record.direction || filter == 'unfinished' && record.status != 'completed' && record.status != 'cancelled') &&
        record.fileName.toLowerCase().contains(query.trim().toLowerCase())).toList();
      if(filtered.isEmpty) { return const EmptyPanel(icon:Icons.search_off,title:'No matching transfers',message:'Try another search or filter.'); }
      final visible = compact ? filtered.take(3) : filtered;
      return Panel(child: Column(children: [for (final record in visible)
        ListTile(contentPadding: EdgeInsets.zero,
          leading: Icon(record.direction == 'sent' ? Icons.north_east_rounded : Icons.south_west_rounded),
          title: Text(record.fileName, maxLines: 2, overflow: TextOverflow.ellipsis),
          subtitle: Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
            Text('${record.status} · ${record.direction} · ${formatBytes(record.transferredBytes)} / ${formatBytes(record.bytes)}'),
            if(record.verified) const Text('SHA-256 verified'),
            if(record.resumable && record.direction == 'sent') TextButton(onPressed:ref.watch(transferProvider).secure && !ref.watch(transferProvider).active ? () => ref.read(transferProvider.notifier).resume(record.id) : null,child:Text(record.status == 'failed' ? 'Validate & retry' : 'Validate & resume')),
            if(record.resumable && record.direction == 'received') const Text('Ready for the original sender to resume after reconnection'),
            if(!record.resumable && const ['paused','interrupted','failed'].contains(record.status)) const Text('Resume data is unavailable; select files for a new approved request.'),
            Wrap(children:[
              if(record.verified && record.direction == 'received') ...[
                TextButton(onPressed:() => ref.read(transferProvider.notifier).command('openFiles',{'id':record.id}),child:const Text('Open first file')),
                TextButton(onPressed:() => ref.read(transferProvider.notifier).command('shareFiles',{'id':record.id}),child:const Text('Share files')),
              ],
              if(record.resumable) TextButton(onPressed:() async { await ref.read(transferProvider.notifier).command('cancel',{'id':record.id}); ref.invalidate(historyProvider); },child:const Text('Cancel saved transfer')),
              TextButton(onPressed:() async {
                final confirmed = await showDialog<bool>(context:context,builder:(dialogContext) => AlertDialog(
                  title:const Text('Delete this transfer?'),
                  content:const Text('History and unfinished data will be removed. Completed destination files are kept.'),
                  actions:[TextButton(onPressed:() => Navigator.pop(dialogContext,false),child:const Text('Keep transfer')),FilledButton(onPressed:() => Navigator.pop(dialogContext,true),child:const Text('Delete'))],
                ));
                if(confirmed == true && context.mounted) {
                  await ref.read(transferProvider.notifier).command('deleteHistory',{'id':record.id}); ref.invalidate(historyProvider);
                }
              },child:const Text('Delete history & partials')),
            ]),
          ])),
      ]));
    },
  );
}
