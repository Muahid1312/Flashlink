import 'package:flashlink/services/local_network.dart';
import 'package:flashlink/services/connection.dart';
import 'local_network_test.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:flashlink/app.dart';
import 'package:flashlink/services/wifi_direct.dart';
import 'wifi_test.dart' show FakeWifiPlatform;
import 'transfer_test.dart' show FakeTransferPlatform;
import 'package:flashlink/services/transfer.dart';
import 'package:flashlink/core/providers.dart';
import 'package:flashlink/core/router.dart';
import 'package:flashlink/data/settings_repository.dart';
import 'package:flashlink/domain/models.dart';

void main() {
  Future<ProviderContainer> launch(WidgetTester tester, {Size size = const Size(430, 932), double textScale = 1}) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({});
    final repository = SettingsRepository(await SharedPreferences.getInstance());
    final wifi = FakeWifiPlatform();
    final local = FakeLocalPlatform();
    addTearDown(local.updates.close);
    final transfer = FakeTransferPlatform();
    addTearDown(transfer.updates.close);
    addTearDown(wifi.updates.close);
    final container = ProviderContainer(overrides: [
      wifiPlatformProvider.overrideWithValue(wifi),
      localPlatformProvider.overrideWithValue(local),
      transferPlatformProvider.overrideWithValue(transfer),
      settingsRepositoryProvider.overrideWithValue(repository),
      historyProvider.overrideWith((ref) async => <TransferRecord>[]),
      storageProvider.overrideWith((ref) async => const StorageInfo(available: 64000000, total: 128000000)),
    ]);
    addTearDown(container.dispose);
    await tester.pumpWidget(UncontrolledProviderScope(container: container, child: const FlashLinkApp()));
    await tester.pumpAndSettle();
    return container;
  }

  testWidgets('home routes to send, picker entry and disabled transfer controls', (tester) async {
    await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'listLibrary') {
        return {'access':'full','more':false,'items':[]};
      }
      throw StateError('Unexpected native library call: ${call.method}');
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    expect(find.text('FlashLink'), findsOneWidget);
    await tester.tap(find.text('SEND'));
    await tester.pumpAndSettle();
    expect(find.text('Select files'), findsOneWidget);
    expect(find.text('No matching files available'), findsOneWidget);
    expect(calls, contains('listLibrary'));
    expect(calls, isNot(contains('pickFiles')));
    await tester.tap(find.text('Done'));
    await tester.pumpAndSettle();
    expect(find.text('Choose files'), findsOneWidget);
    await tester.scrollUntilVisible(find.text('Send selected files'), 300, scrollable: find.byType(Scrollable).last);
    final button = tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Send selected files'));
    expect(button.onPressed, isNull);
    await tester.ensureVisible(find.text('View transfer screen'));
    await tester.tap(find.text('View transfer screen'));
    await tester.pumpAndSettle();
    expect(find.text('Current speed: — MB/s'), findsOneWidget);
    expect(find.text('No active transfer'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('all screens render on a narrow phone with large text and no fake data', (tester) async {
    final container = await launch(tester, size: const Size(320, 800), textScale: 1.4);
    for (final route in ['/', '/nearby', '/history', '/settings', '/send', '/receive', '/transfer', '/diagnostics']) {
      container.read(routerProvider).go(route);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull, reason: route);
    }
  });

  testWidgets('settings switches light and dark themes and edits device name', (tester) async {
    final container = await launch(tester);
    await tester.tap(find.text('Settings'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('theme-dark')));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).theme, ThemeMode.dark);
    expect(Theme.of(tester.element(find.text('Make it yours.'))).brightness, Brightness.dark);
    await tester.tap(find.byKey(const ValueKey('theme-light')));
    await tester.pumpAndSettle();
    expect(Theme.of(tester.element(find.text('Make it yours.'))).brightness, Brightness.light);
    await tester.scrollUntilVisible(find.text('Display name'), 250, scrollable: find.byType(Scrollable).first);
    await tester.tap(find.text('Display name'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextFormField), 'Kitchen Pixel');
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(container.read(settingsProvider).deviceName, 'Kitchen Pixel');
    expect(find.text('Kitchen Pixel'), findsOneWidget);
  });

  testWidgets('home Receive starts one bounded local invitation when Wi-Fi is available', (tester) async {
    final container = await launch(tester);
    final local = container.read(localPlatformProvider) as FakeLocalPlatform;
    local.emit({'revision':1,'available':true});
    await tester.pumpAndSettle();
    await tester.tap(find.text('RECEIVE'));
    await tester.pumpAndSettle();
    expect(local.calls.where((call) => call == 'startHost'),hasLength(1));
    local.emit({'revision':2,'available':true});
    await tester.pumpAndSettle();
    expect(local.calls.where((call) => call == 'startHost'),hasLength(1));
    expect(container.read(transferProvider).secure,isFalse);
    expect(tester.takeException(),isNull);
  });

  testWidgets('receiver needs no Wi-Fi Direct permission; optional Direct stays in advanced', (tester) async {
    final container = await launch(tester);
    container.read(routerProvider).go('/receive');
    await tester.pumpAndSettle();
    expect(find.text('Start receiving'), findsOneWidget);
    expect(find.text('Scan receiver QR'), findsNothing);
    expect(find.text('Allow discovery access'), findsNothing);
    container.read(routerProvider).go('/nearby');
    await tester.pumpAndSettle();
    expect(find.text('Connection method'), findsOneWidget);
    container.read(connectionMethodProvider.notifier).select(ConnectionMethod.wifiDirect);
    await tester.pumpAndSettle();
    expect(find.text('Permission required'), findsOneWidget);
    expect(find.text('No devices to show'), findsOneWidget);
  });
  testWidgets('sender uses LAN by default with QR and an optional invitation fallback', (tester) async {
    final container = await launch(tester, size: const Size(320, 800), textScale: 1.4);
    container.read(routerProvider).go('/send');
    await tester.pumpAndSettle();
    expect(find.text('Scan receiver QR'), findsOneWidget);
    expect(find.text('Start receiving'), findsNothing);
    expect(find.text('Connection method'), findsNothing);
    await tester.scrollUntilVisible(find.text('Paste invitation instead'), 300, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text('Paste invitation instead'));
    await tester.pumpAndSettle();
    expect(find.text('Connect with invitation'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('receiver action is not silently disabled when local network is missing', (tester) async {
    final container = await launch(tester);
    final local = container.read(localPlatformProvider) as FakeLocalPlatform;
    local.fail = true;
    container.read(routerProvider).go('/receive');
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Start receiving'));
    await tester.tap(find.text('Start receiving'));
    await tester.pumpAndSettle();
    expect(local.calls, contains('startHost'));
    expect(find.textContaining('isolate clients'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
  testWidgets('selected files trigger nearby search once and a receiver tap starts pairing without an extra dialog', (tester) async {
    final container = await launch(tester);
    final local = container.read(localPlatformProvider) as FakeLocalPlatform;
    final transfer = container.read(transferPlatformProvider) as FakeTransferPlatform;
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (_) async => [
      {'uri': 'content://documents/42', 'name': 'paper.pdf', 'bytes': 1234, 'mimeType': 'application/pdf'},
    ]);
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    container.read(routerProvider).go('/send');
    local.emit({'revision': 1, 'available': true});
    await tester.pumpAndSettle();
    expect(local.calls.where((call) => call == 'discover'), isEmpty);
    await tester.tap(find.text('Choose files'));
    await tester.pumpAndSettle();
    expect(local.calls.where((call) => call == 'discover'), hasLength(1));
    final pin = 'a' * 64;
    local.emit({'revision': 2, 'available': true, 'discovering': true, 'peers': [
      {'name': 'Nearby phone', 'uri': 'flashlink://pair?v=1&pin=$pin&name=Nearby%20phone'},
    ]});
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('Nearby phone'), 200, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text('Nearby phone'));
    await tester.pumpAndSettle();
    expect(find.text('Connect to receiver?'), findsNothing);
    expect(local.calls.last, 'connect');
    expect(transfer.calls, contains('approvePairing'));
    expect(container.read(transferProvider).secure, isFalse);
    expect(local.calls.where((call) => call == 'discover'), hasLength(1));
    expect(tester.takeException(), isNull);
  });

  testWidgets('device library selects photos and videos across tabs without system picker', (tester) async {
    final container = await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'libraryThumbnail') { return null; }
      if (call.method == 'listLibrary') {
        final category = (call.arguments as Map)['category'];
        final video = category == 'videos';
        return {'access':'full','more':false,'items':[
          {'uri':video ? 'content://media/video/2' : 'content://media/image/1',
            'name':video ? 'clip.mp4' : 'photo.jpg','bytes':1234,'mimeType':video ? 'video/mp4' : 'image/jpeg'},
        ]};
      }
      throw StateError('Unexpected picker call');
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    container.read(routerProvider).go('/send');
    await tester.pumpAndSettle();
    await tester.tap(find.text('Browse device library'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('photo.jpg'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Videos'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('clip.mp4'));
    await tester.pumpAndSettle();
    expect(container.read(selectionProvider).asData!.value.length, 2);
    await tester.tap(find.text('Done'));
    await tester.pumpAndSettle();
    expect(calls, isNot(contains('pickFiles')));
    expect(tester.takeException(), isNull);
  });

  testWidgets('library bulk selection and sorting operate without the system picker', (tester) async {
    final container = await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final sorts = <String>[];
    messenger.setMockMethodCallHandler(channel,(call) async {
      if(call.method == 'libraryThumbnail') { return null; }
      if(call.method == 'listLibrary') {
        sorts.add((call.arguments as Map)['sort'] as String);
        return {'access':'full','more':false,'items':[
          {'uri':'content://media/image/1','name':'one.jpg','bytes':100,'mimeType':'image/jpeg'},
          {'uri':'content://media/image/2','name':'two.jpg','bytes':200,'mimeType':'image/jpeg'},
        ]};
      }
      throw StateError('Unexpected native picker call');
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    container.read(routerProvider).go('/library');
    await tester.pumpAndSettle();
    await tester.tap(find.text('Select loaded'));
    await tester.pumpAndSettle();
    expect(container.read(selectionProvider).asData!.value.length,2);
    await tester.tap(find.text('Deselect loaded'));
    await tester.pumpAndSettle();
    expect(container.read(selectionProvider).asData!.value,isEmpty);
    await tester.tap(find.byTooltip('Sort files'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Largest first'));
    await tester.pumpAndSettle();
    expect(sorts,contains('size'));
    expect(tester.takeException(),isNull);
  });

  testWidgets('library errors show a retry action that reloads the native catalog', (tester) async {
    final container = await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var attempts = 0;
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'listLibrary') { throw StateError('Unexpected method'); }
      attempts++;
      if (attempts == 1) { throw PlatformException(code:'LIBRARY_UNAVAILABLE'); }
      return {'access':'full','more':false,'items':[]};
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    container.read(routerProvider).go('/library');
    await tester.pumpAndSettle();
    await tester.tap(find.text('Library unavailable. Check access and try again.'));
    await tester.pumpAndSettle();
    expect(attempts,2);
    expect(find.text('No matching files available'), findsOneWidget);
    expect(tester.takeException(),isNull);
  });

  testWidgets('library search requests the whole category rather than filtering only the loaded page', (tester) async {
    final container = await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final queries = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'libraryThumbnail') { return null; }
      if (call.method == 'listLibrary') {
        final query = (call.arguments as Map)['search'] as String;
        queries.add(query);
        return {'access':'full','more':false,'items':query.isEmpty ? [] : [
          {'uri':'content://media/image/900','name':'mountain.jpg','bytes':100,'mimeType':'image/jpeg'},
        ]};
      }
      throw StateError('Unexpected native method');
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    container.read(routerProvider).go('/library');
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField),'mountain');
    await tester.pump(const Duration(milliseconds:300));
    await tester.pumpAndSettle();
    expect(queries, contains('mountain'));
    expect(find.text('mountain.jpg'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('granted folder navigation selects a nested file without repeated picker', (tester) async {
    final container = await launch(tester);
    const channel = MethodChannel('app.flashlink/native.v1');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if(call.method == 'listLibrary') { return {'access':'full','more':false,'items':[]}; }
      if(call.method == 'listGrantedFolder') {
        final nested = (call.arguments as Map)['uri'] != null;
        return {'granted':true,'more':false,'items':[
          {'uri':nested ? 'content://documents/tree/folder/document/report' : 'content://documents/tree/folder/document/sub',
           'name':nested ? 'report.pdf' : 'Reports','bytes':nested ? 100 : null,'folder':!nested,'mimeType':nested ? 'application/pdf' : 'vnd.android.document/directory'},
        ]};
      }
      throw StateError('Unexpected native method');
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    container.read(routerProvider).go('/library?category=documents');
    await tester.pumpAndSettle();
    await tester.tap(find.text('Browse granted folder'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Reports'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('report.pdf'));
    await tester.pumpAndSettle();
    expect(container.read(selectionProvider).asData!.value.single.name,'report.pdf');
    expect(calls, isNot(contains('chooseLibraryFolder')));
    expect(tester.takeException(),isNull);
  });

  testWidgets('automatic destination permits accepting without opening picker', (tester) async {
    final container = await launch(tester);
    final platform = container.read(transferPlatformProvider) as FakeTransferPlatform;
    platform.emit({'status':'waitingForApproval','direction':'received','ready':true,'secure':true,'id':'incoming',
      'destinationChosen':true,'destinationLabel':'Download/FlashLink','fileCount':1,'total':1234,
      'files':[{'name':'photo.jpg','size':1234,'mime':'image/jpeg'}]});
    container.read(routerProvider).go('/transfer');
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('Accept files'), 300, scrollable: find.byType(Scrollable).last);
    expect(find.text('Destination: Download/FlashLink'), findsOneWidget);
    final accept = tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Accept files'));
    expect(accept.onPressed, isNotNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('incoming files preview shows sizes and supports choosing a folder before approval', (tester) async {
    final container = await launch(tester, size: const Size(320, 800), textScale: 1.4);
    final platform = container.read(transferPlatformProvider) as FakeTransferPlatform;
    platform.emit({'status':'waitingForApproval','direction':'received','ready':true,'secure':true,'id':'incoming',
      'fileCount':1,'total':1234,'peer':'Approved peer','files':[{'name':'image.jpg','size':1234,'mime':'image/jpeg'}]});
    container.read(routerProvider).go('/transfer');
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('Choose destination folder'), 300, scrollable: find.byType(Scrollable).last);
    expect(find.text('1.2 KB · image/jpeg'), findsOneWidget);
    final choose = tester.widget<TextButton>(find.widgetWithText(TextButton, 'Choose destination folder'));
    final accept = tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Accept files'));
    expect(choose.onPressed, isNotNull); expect(accept.onPressed, isNull);
    expect(tester.takeException(), isNull);
  });

}
