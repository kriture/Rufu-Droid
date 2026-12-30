# Rufus Android

A Rufus-style bootable USB writer that runs on an Android phone, using a USB-OTG
connection to talk directly to a USB flash drive — no PC required.

## How to get the APK (zero local setup)

1. Create a new GitHub repository and push this entire folder to it.
2. GitHub Actions (`.github/workflows/build.yml`) runs automatically on push and
   compiles a debug APK using GitHub's own build servers.
3. Go to the repo's **Actions** tab → the latest run → **Artifacts** →
   download `rufus-android-debug-apk`. Unzip it to get `app-debug.apk`.
4. Copy the APK to your phone and install it (enable "install unknown apps" for
   your file manager/browser first).

No Android Studio, no local SDK, nothing to configure — GitHub does the compiling.

## What's real vs. documented-as-a-gap

This is a genuinely functional core, not a mockup — but two pieces of "real Rufus"
need native filesystem code that doesn't exist in pure Kotlin/JVM, and I built
honest extension points for them rather than faking success. Specifically:

| Feature | Status |
|---|---|
| USB OTG mass-storage communication (Bulk-Only Transport + SCSI) | **Fully implemented** (`usb/BulkOnlyTransport.kt`) |
| Raw "DD mode" image writing (works for virtually all modern Linux ISOs) | **Fully implemented** (`writer/ImageWriter.kt`) |
| MBR and GPT partition table construction | **Fully implemented** (`writer/PartitionTableWriter.kt`) |
| FAT32 formatting | **Fully implemented** (`writer/Fat32Formatter.kt`) |
| In-app ISO downloading | **Fully implemented** via Android `DownloadManager` |
| Windows install.wim >4GB handling | Detection implemented; actual splitting needs the `wimlib` native binary (see `WindowsIsoHandler.kt` for the integration point and why) |
| NTFS formatting (what Rufus actually uses for big Windows data partitions) | **Not implemented** — no pure-JVM NTFS writer exists; needs a bundled native library (libntfs-3g via NDK). Documented extension point: `NtfsFormatter` interface |
| ext4 persistent-storage partition for Linux live USBs | Partition planning implemented; actual `mke2fs` needs a native binary too — see `PersistentOverlay.kt` |

**Practical upshot:** anything that boots from a plain ISO written byte-for-byte
(nearly every Linux distro's "hybrid ISO") works with the raw DD mode out of the
box. Windows and ext4-persistence need either (a) a native helper binary added
to `app/src/main/jniLibs/`, or (b) pre-processing the image on a PC first and
then using this app just for the raw write step.

## Architecture

```
usb/
  UsbDriveManager   – discovers mass-storage USB devices, handles permission prompts
  BulkOnlyTransport – the actual USB wire protocol (CBW/CSW + SCSI commands)
writer/
  ImageWriter            – sector-by-sector raw image write with progress
  PartitionTableWriter   – MBR/GPT bytes, no external tool needed
  Fat32Formatter         – writes a valid empty FAT32 filesystem
  WindowsIsoHandler      – WIM size detection/splitting integration point
  PersistentOverlay      – persistence partition planning
  FlashForegroundService – keeps the write alive with a progress notification
download/
  IsoDownloadManager – wraps Android's DownloadManager for ISO downloads
ui/
  MainViewModel – app state and the write pipeline
  MainScreen    – Compose UI: device list, file picker, mode selector, progress
```

## Safety note

This app writes raw sectors directly to whatever USB device you select — same as
real Rufus or `dd`. There's no undo. The UI has a warning, but please still
double-check device selection before hitting Start, especially if you ever have
more than one USB storage device attached at once.

## Extending it

- **Add NTFS support:** build `libntfs-3g` for `arm64-v8a`/`armeabi-v7a` via NDK,
  drop the `.so` into `app/src/main/jniLibs/<abi>/`, implement `NtfsFormatter`
  with JNI calls into it.
- **Add WIM splitting:** bundle a static `wimlib-imagex` binary (arm builds are
  published by the wimlib project) in `app/src/main/assets/`, extract it to
  `filesDir` on first run with the executable bit set, and call
  `WindowsIsoHandler.splitWithWimlib` with its path.
- **Add ext4 persistence:** same pattern with a static `mke2fs` binary.
