import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:qr_flutter/qr_flutter.dart';
import '../core/providers.dart';
import '../services/local_network.dart';
import '../services/transfer.dart';
import '../shared/widgets.dart';
import 'connection_widgets.dart';
import 'qr_scanner_screen.dart';

class LocalConnectionPanel extends ConsumerStatefulWidget {
  const LocalConnectionPanel({super.key, this.receiving = false, this.advanced = false, this.autoDiscover = false,this.autoHost = false});
  final bool receiving;
  final bool advanced;
  final bool autoDiscover;
  final bool autoHost;
  @override
  ConsumerState<LocalConnectionPanel> createState() => _LocalConnectionPanelState();
}
class _LocalConnectionPanelState extends ConsumerState<LocalConnectionPanel> {
  final _link = TextEditingController();
  String? _address;
  bool _pending = false;
  bool _autoDiscoveryRequested = false;
  bool _autoHostRequested = false;
  String? _error;
  String? _operation;
  Future<void> _run(String method, String label, [Map<String, Object?>? args]) async {
    if (_pending) { return; }
    setState(() { _pending = true; _operation = label; _error = null; });
    try {
      await ref.read(localProvider.notifier).command(method, args);
    } finally {
      if (mounted) { setState(() { _pending = false; _operation = null; }); }
    }
  }
  Future<void> _startReceiver() async {
    _autoHostRequested = true;
    final settings = ref.read(settingsProvider);
    await _run('startHost','Starting receiver…',{'name':settings.deviceName,'address':_address,'bufferSize':settings.transferBufferBytes});
  }
  @override
  void dispose() { _link.dispose(); super.dispose(); }
  Future<void> _scan() async {
    final link = await Navigator.of(context).push<String>(MaterialPageRoute(builder: (_) => const QrScannerScreen()));
    if (link != null && mounted) { await _connect(link); }
  }
  Future<void> _connect(String text, {bool confirm = true}) async {
    if (_pending || ref.read(transferProvider).active || ref.read(transferProvider).ready) { return; }
    LocalInvitation invitation;
    try { invitation = LocalInvitation.parse(text); }
    on FormatException catch (e) { setState(() => _error = e.message); return; }
    setState(() { _pending = true; _operation = 'Connecting to receiver…'; _error = null; });
    try {
    final accepted = !confirm ? true : await showDialog<bool>(context: context, builder: (context) => AlertDialog(
      title: const Text('Connect to receiver?'),
      content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(invitation.name),
        const SizedBox(height: 12),
        const Text('Use a QR from the receiving phone. After connecting, compare the six-digit code on both screens and accept on the receiver only if it matches.'),
        ExpansionTile(title: const Text('Receiver fingerprint'), children: [SelectableText(invitation.fingerprint)]),
      ])),
      actions: [TextButton(onPressed: () => Navigator.pop(context, false), child: const Text('Cancel')),
        FilledButton(onPressed: () => Navigator.pop(context, true), child: const Text('Connect'))],
    ));
    if (accepted != true || !mounted) { return; }
      final transfer = ref.read(transferProvider);
      if (transfer.active || transfer.ready) { return; }
      await ref.read(localProvider.notifier).connectInvitation(invitation,
        name: ref.read(settingsProvider).deviceName, bufferSize: ref.read(settingsProvider).transferBufferBytes);
      ref.invalidate(pairingProvider);
    } on PlatformException catch (e) { if (mounted) { setState(() => _error = e.message ?? 'Pairing failed. Scan a fresh receiver QR.'); } }
    catch (_) { if (mounted) { setState(() => _error = 'Pairing unavailable. Retry on Android.'); } }
    finally { if (mounted) { setState(() { _pending = false; _operation = null; }); } }
  }
  @override
  Widget build(BuildContext context) {
    final local = ref.watch(localProvider);
    final transfer = ref.watch(transferProvider);
    final blocked = _pending || transfer.active || transfer.ready;
    final controller = ref.read(localProvider.notifier);
    final ticket = local.listening ? local.invitation : null;
    final receiving = widget.receiving || widget.advanced;
    final sending = !widget.receiving || widget.advanced;
    final addresses = local.addresses.map((e) => e['address'] as String).toList();
    if(widget.autoHost && widget.receiving && !widget.advanced && local.available && !local.listening && !blocked && !_autoHostRequested) {
      _autoHostRequested = true;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if(!mounted || ModalRoute.of(context)?.isCurrent != true) { return; }
        final current = ref.read(localProvider);
        final session = ref.read(transferProvider);
        if(current.available && !current.listening && !session.active && !session.ready && !_pending) { _startReceiver(); }
      });
    }
    if (widget.autoDiscover && !widget.advanced && !widget.receiving && local.available && !blocked && !_autoDiscoveryRequested) {
      _autoDiscoveryRequested = true;
      if (!local.discovering && local.peers.isEmpty) {
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (!mounted || !widget.autoDiscover || ModalRoute.of(context)?.isCurrent != true) { return; }
          final current = ref.read(localProvider);
          final session = ref.read(transferProvider);
          if (current.available && !current.discovering && current.peers.isEmpty && !session.active && !session.ready && !_pending) {
            _run('discover', 'Starting nearby search…');
          }
        });
      }
    }
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      if (transfer.phase == TransferPhase.connectionApproval) ...[const IncomingConnectionPanel(), const SizedBox(height: 16)],
      Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Semantics(liveRegion: true, child: StatusPill(label: transfer.secure ? 'Connected · encrypted' : transfer.active ? transfer.label : local.label,
          icon: transfer.secure ? Icons.verified_user_outlined : Icons.wifi_rounded)),
        const SizedBox(height: 12),
        if (!transfer.secure && !transfer.active) ...[
          const Text('Use the same Wi-Fi or join the receiver’s hotspot. No internet needed. For large files, prefer 5 GHz when both phones support it and are nearby.'),
          Wrap(spacing: 8, children: [
            TextButton(onPressed: () => controller.command('openWifiSettings'), child: const Text('Wi-Fi settings')),
            TextButton(onPressed: () => controller.command('openHotspotSettings'), child: const Text('Hotspot settings')),
          ]),
        ],
        if (_operation != null) ...[
          const LinearProgressIndicator(),
          const SizedBox(height: 8),
          Semantics(liveRegion: true, child: Text(_operation!)),
        ],
        if (local.message != null) Semantics(liveRegion: true, child: Text(local.message!)),
        if (_error != null) Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
        if (transfer.data['connectionMethod'] == 'localWifi' && transfer.data['message'] != null) Text(transfer.data['message'].toString()),
        if (transfer.data['pairingCode'] != null && !transfer.secure && transfer.active && transfer.phase != TransferPhase.connectionApproval) ...[
          const SizedBox(height: 12),
          Text(transfer.data['pairingCode'].toString(), textAlign: TextAlign.center, style: Theme.of(context).textTheme.headlineLarge),
          const Text('Compare this code on both phones. Accept on the receiver only if they match.', textAlign: TextAlign.center),
        ],
        if (!local.available && !transfer.secure) ...[
          Text(local.data['networkHint'] as String? ?? 'No local address found. Join Wi-Fi or enable a hotspot, then refresh.'),
          if (!blocked) FilledButton.tonalIcon(onPressed: () => _run(widget.receiving ? 'openHotspotSettings' : 'openWifiSettings', 'Opening Android network settings…'),
            icon: const Icon(Icons.wifi_rounded), label: Text(widget.receiving ? 'Set up hotspot' : 'Join receiver hotspot')),
        ],
        if (widget.advanced && addresses.isNotEmpty) DropdownButtonFormField<String>(
          initialValue: addresses.contains(_address) ? _address : null, key: ValueKey(addresses.join(',')), isExpanded: true,
          decoration: const InputDecoration(labelText: 'Listening address (automatic by default)'),
          items: [for (final address in addresses) DropdownMenuItem(value: address, child: Text(address))],
          onChanged: blocked ? null : (value) => setState(() => _address = value)),
        if (receiving && !transfer.secure) ...[
          const SizedBox(height: 12),
          FilledButton.icon(onPressed: blocked ? null : _startReceiver,
            icon: const Icon(Icons.qr_code_rounded), label: const Text('Start receiving')),
        ],
        if (sending && !transfer.secure && !transfer.active) ...[
          const SizedBox(height: 12),
          FilledButton.icon(onPressed: blocked ? null : () {
            _autoDiscoveryRequested = true;
            _run(local.discovering ? 'stopDiscovery' : 'discover', local.discovering ? 'Stopping search…' : 'Starting nearby search…');
          }, icon: const Icon(Icons.devices_rounded), label: Text(local.discovering ? 'Stop search' : 'Find receiver')),
          if (local.peers.isNotEmpty) ...[
            const SizedBox(height: 8),
            const Text('Nearby receivers · tap the intended phone, then compare codes on both screens.'),
            for (final peer in local.peers) ListTile(
              contentPadding: EdgeInsets.zero,
              leading: const Icon(Icons.smartphone_rounded),
              title: Text(peer['name'] as String),
              subtitle: const Text('Not verified yet'),
              trailing: const Icon(Icons.chevron_right_rounded),
              onTap: blocked ? null : () => _connect(peer['uri'] as String, confirm: false)),
          ],
          if (local.discovering && local.peers.isEmpty) const Padding(padding: EdgeInsets.symmetric(vertical: 12), child: Text('Searching for receivers…')),
          OutlinedButton.icon(onPressed: blocked ? null : _scan,
            icon: const Icon(Icons.qr_code_scanner_rounded), label: const Text('Scan receiver QR')),
          const Text('If a receiver does not appear, use its QR. Both phones must be on the same local network.'),
        ],
        if (!transfer.secure && !transfer.active) TextButton(onPressed: _pending ? null : () => _run('snapshot', 'Checking Wi-Fi…'), child: const Text('Refresh Wi-Fi status')),
        if (transfer.active || transfer.ready) TextButton(onPressed: () => ref.read(transferProvider.notifier).command('cancel'), child: const Text('Disconnect')),
      ])),
      if (ticket != null) ...[
        const SizedBox(height: 16),
        Panel(child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Text('Ready to connect', style: Theme.of(context).textTheme.titleMedium),
          const Text('On the sender, tap Find receiver and select this phone, or scan this QR. This invitation expires after two minutes.'),
          const SizedBox(height: 12),
          LayoutBuilder(builder: (context, constraints) => Center(child: Container(color: Colors.white, padding: const EdgeInsets.all(10),
            child: QrImageView(data: ticket['uri'] as String, size: (constraints.maxWidth - 20).clamp(80.0, 220.0), backgroundColor: Colors.white)))),
          TextButton.icon(onPressed: () => Clipboard.setData(ClipboardData(text: ticket['uri'] as String)), icon: const Icon(Icons.copy_rounded), label: const Text('Copy invitation')),
          if (widget.advanced) ...[Text('${ticket['host']}:${ticket['port']}'), SelectableText(ticket['fingerprint'] as String)],
        ])),
      ],
      if (sending && !blocked) ...[
        ExpansionTile(title: const Text('Paste invitation instead'), children: [
          TextField(controller: _link, maxLength: 2048, minLines: 1, maxLines: 4, autocorrect: false, enableSuggestions: false,
            decoration: const InputDecoration(labelText: 'FlashLink invitation link')),
          FilledButton(onPressed: () => _connect(_link.text), child: const Text('Connect with invitation')),
        ]),
      ],
    ]);
  }
}
