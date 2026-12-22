# Traccar Client SDK

An Android background location tracking SDK for [Traccar](https://www.traccar.org) - and any other server that accepts the same simple HTTP or sealed UDP protocol. Runs on Android, with Flutter and React Native wrappers.

- **Native** - Maven Central (`org.traccar:traccar-client-sdk`)
- **Flutter** - pub.dev (`traccar_client_sdk`)
- **React Native** - npm (`react-native-traccar-client-sdk`)

## Transport

`Uploader` has Android implementations for HTTP and sealed UDP:

- HTTP posts the standard OsmAnd-compatible form.
- UDP sends the same form as an AES-GCM sealed packet:
  - header: `UI`, version `1`, key id, timestamp, 12-byte nonce;
  - header is also used as AES-GCM AAD;
  - default key id is `1`;
  - the 32-byte AES key is base64 encoded in config and stored with the rest of the config in the SDK's private app database so background restarts can keep uploading.

If `udpHost` is configured but `udpKey` is missing, the SDK installs a disabled uploader. It does not create `UdpUploader` and does not fall back to HTTP.

For movement-triggered reporting (`distanceMeters > 0`), one packet is sent. For interval reporting (`distanceMeters == 0`), the SDK sends one packet per configured minute, capped at five packets and five minutes:

```text
interval=60s  -> 1 packet
interval=180s -> 3 packets
interval=300s -> 5 packets
```

Copies use the same timestamp and nonce so the server can discard duplicates before decryption. The server must deduplicate by key id plus nonce for at least five minutes.

## Reliability and power

The Android queue keeps at most `queueCapacity` positions and discards records older than `queueTtlSeconds` (including the `alarm` field). The sync loop uploads up to `queueBatchSize` positions at a time and retries with exponential backoff plus jitter; after `maxUploadAttempts` failures it logs and keeps the batch for further retries instead of discarding positions, relying on the queue capacity and TTL to bound storage. Sealed packets are cached across retries so retries and copies reuse the same nonce.

Under low battery, Power Save, or Doze, UDP redundancy copies are disabled while the position itself is still sent. Android uses `LocationManager` and a position-based stationary detector exclusively; there are no Google Play Services dependencies. While stationary, a single fresh fix is polled on an interval independent of the heartbeat (default heartbeat 300s, `0` disables it); the exit radius is capped at the reporting distance so movement always resumes tracking. The position filter applies distance, time and angle triggers as OR conditions using the raw config, while provider throttling uses the distance-driven effective config.

SDK logs are trimmed in batches and support incremental reads through `getLogs(sinceMs)`.

## Documentation

Full documentation - installation, configuration, API, and architecture - is on the Traccar website:

- **Overview:** https://www.traccar.org/traccar-client-sdk/
- **Flutter:** https://www.traccar.org/traccar-client-sdk-flutter/
- **React Native:** https://www.traccar.org/traccar-client-sdk-react-native/

## Development

Use JDK 17 or newer supported by Gradle and Android SDK 37 for native builds. The Gradle wrapper pins the build tool version. Flutter development requires Flutter 3.47+ and Dart 3.13+; the React Native package uses Node.js 24.

```sh
./gradlew :samples:android:assembleDebug
(cd flutter && flutter pub get && flutter analyze)
(cd react-native && npm ci && npm run typecheck)
```

Local Android apps in sibling repositories can substitute the Maven dependency with this source tree through a Gradle composite build. The guard checks for `core/build.gradle.kts` before enabling the substitution.

## License

Apache License 2.0. See [LICENSE](LICENSE).
