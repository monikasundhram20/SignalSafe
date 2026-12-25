# SignalSafe — Offline Emergency & Voice Mesh App

SignalSafe is an Android Kotlin application designed to send and receive messages and SOS emergency alerts **without internet or cellular signal** using a dual-mode **Bluetooth Low Energy (BLE) GATT Mesh + Classic Bluetooth Insecure RFCOMM** engine.

## Features
- **Zero-Internet Offline Messaging**: Persistent foreground service (`BleMeshService`) with BLE GATT Server/Client, chunked packet reassembly, delivery acknowledgments (`Sent ✓` / `Delivered ✓✓`), multi-hop relay (`TTL = 3`), and Classic Bluetooth RFCOMM fallback.
- **Offline Voice Assistant**: `SpeechRecognizer` (offline-preferred) voice commands (`"Send SOS"`, `"Send message ..."`, `"Read messages"`, `"Scan nearby"`) and `TextToSpeech` auto-readout for incoming messages.
- **Emergency SOS & Quick Alerts**: Concentric SOS trigger + quick incident alerts (Medical, Fire, Accident, Flood) with loud alarm siren and vibration.
- **Offline GPS Location**: Active `LocationManager` GPS coordinate sharing in chat and SOS alerts without mobile data.
- **Local SQLite Storage**: Persistent message history and emergency contacts (`SignalSafeDbHelper`).

## Download APK & Demo Video
Check the **[Releases](../../releases)** section to download the pre-built `SignalSafe-app-debug.apk` and `SignalSafe-Demo.mp4`.
