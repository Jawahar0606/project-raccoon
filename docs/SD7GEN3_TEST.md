# Snapdragon 7 Gen 3 / Adreno 720 test edition

This experimental build targets a 1280×720 output surface at 60 FPS. On a display
that is too small for that surface the existing display-size limit applies.
Low preset, 16:9, FSR Balanced, Interlaced Auto, DXVK 2.6.9 GPL+Async, two shader
threads, frame queue 2, FPS HUD enabled. CPU count and VRAM budget remain automatic.
The native runtime is compiled with Cortex-A715 tuning without changing its ARM ISA target.

FSR is the game's existing FidelityFX setting, not a newly injected upscaler;
the output surface is 720p, but internal shading resolution can be lower. Change
FSR or Interlaced settings in the launcher to compare image quality. Tap the
Snapdragon profile button to restore the experimental defaults.

Turnip R3 is the publisher's experimental Android A710/A720/A722 archive; it
uses sysmem on the target GPU. Auto uses it on Adreno 720 with Android 14+
(conservative compatibility gate) and otherwise selects stock Vulkan.
Manual System Vulkan and DXVK 1.9.2 remain available. Automatic fallback handles
detectable loader/probe errors, not native driver crashes or hangs.

The GitHub Actions artifact is a separately installable APK (application ID
ch.plum.re2recomp.sd7gen3). Import your legally owned DX11 non-RT PC installation
into this edition. No game files are packaged. The build uses the upstream
signing flow; without a persistent signing key, future APKs may require a
reinstall. Back up saves before uninstalling.

## Device test
1. Apply the Snapdragon profile. Launch, check FPS HUD and play the same area
   for 10–15 minutes. Let the initial shader/JIT caches warm up.
2. Report the FPS range, major stutters, visual artifacts, and temperature if
   available. Copy Runtime Log from the launcher after returning.
3. If unstable, compare System Vulkan and DXVK 1.9.2 separately. For artifacts,
   use TBDR Safe Mode or disable interlaced rendering. For performance compare
   FSR Quality, Balanced, and Performance while keeping output at 720p.
4. Do not clear caches between warm runs, unless diagnosing a cache issue.

60 FPS is a target, not a measured result. No root, CPU affinity lock,
overclock or forced thermal override is required.
