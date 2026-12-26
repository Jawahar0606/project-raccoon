# SD7 Gen 3 / Adreno 720 DX11 non-RT compatibility test

This branch is based on upstream Resident Evil 2 Android **v0.3.13**, exact commit `316a16531a3a5e77cec0fc103b82149538727ffa` (preserved by independent forks). It keeps upstream Win64 runtime, Cranelift ARM64 translation, DXVK Native 1.9.2b, memory-cap and shader fixes. It deliberately does not merge the older Raccoon runtime or DXVK 2.6.9 modifications.

Install the new APK alongside your previous builds. App ID: `ch.plum.re2recomp.sd7gen3.stable`. It does not include game files. Import your own Steam DX11 non-RT game folder or use the documented importer. Back up your saves before moving game data. The game installation must match the supported non-RT branch.

1. First use **Compatibility · 720p / 30**: stock Vulkan, low preset, FSR off. This isolates the driver and most optional settings.
2. Press Play and wait for first launch compilation. The overlay reports elapsed time and compiled/cached functions. If no frame appears after a few minutes, press Return to launcher and export the runtime log without ADB. The export includes the executable size and SHA-256 (not the executable), runtime log, stderr and app logcat.
3. After the title screen and actual gameplay work, select **Performance · 720p / 60 (test)** to test exact Turnip R3, low preset, FSR Quality. The R3 driver is opt-in and only selected on detected Adreno 720. If its adapter probe fails, system Vulkan is used. If instability occurs after a successful probe, switch manually to stock Vulkan.
4. Keep shader and CPU translation caches between launches. The 720p option retains the upstream display aspect ratio (1280px landscape width on larger screens; actual height depends on the phone). This is a resolution class, not a guarantee of 1280x720.
5. FSR selection uses upstream DX11 INI configuration (Auto, Off, Ultra Quality, Quality, Balanced, Performance). 30 and 60 FPS caps are selectable; no frame generation is used.

Exact bundled driver archive: `Turnip-v27.0.0-20261225-r3-710-720-Test.zip`; archive and ELF SHA-256 verified during build. The app is signed and the release contains only the APK if publishing succeeds. The APK is a compatibility test, not a device-verified game build. A successful compilation cannot prove the black-screen issue is resolved; actual menu, gameplay, pause/resume, save/load, and sustained frame-time tests are required.
