# traccar_client_sdk

Flutter plugin for background location tracking. Wraps the [Traccar Client SDK](https://github.com/traccar/traccar-client-sdk) for Android. Position updates can be sent over HTTP or as sealed UDP packets that work with [Traccar](https://www.traccar.org) and any compatible server.

Requires Flutter 3.47+, Dart 3.13+, Android API 24+, Android SDK 37+ and Kotlin 2.4.20+.

```yaml
dependencies:
  traccar_client_sdk: ^1.1.4
```

## UDP configuration

```dart
Config(
  serverUrl: 'http://127.0.0.1/',
  deviceId: 'bemin',
  udpHost: 'example.com',
  udpPort: 5055,
  udpKeyId: 1,          // default: 1
  udpKey: '<base64 32-byte key>',
  location: LocationConfig(distanceMeters: 0, intervalSeconds: 300),
)
```

`udpKey` is held in memory by the SDK and is not persisted to `tracker.db`. If `udpHost` is set but `udpKey` is missing, uploads are disabled; there is no HTTP fallback.

`sendSealed()` is available for one-off sealed UDP payloads such as relay address updates. Continuous position reporting is handled natively by the SDK uploader.

## Documentation

Full documentation - installation, usage, configuration, and permissions - is on the Traccar website:

**https://www.traccar.org/traccar-client-sdk-flutter/**

## License

Apache License 2.0 - see [LICENSE](LICENSE).
