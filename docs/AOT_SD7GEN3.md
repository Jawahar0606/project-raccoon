# Project Raccoon — Snapdragon 7 Gen 3 strict AOT test

This separate test edition runs only precompiled guest CPU instructions on Android. It does **not** include PC game files or game-derived machine code. It targets Adreno 720 / 720p / 60 FPS; neither FPS nor launch compatibility has been measured on the phone. Vulkan may still compile its graphics shaders.

## First prepare your own game on Windows

1. Install Ubuntu 24.04 under WSL 2 on Windows if not already installed: run `wsl --install -d Ubuntu-24.04` in an administrator PowerShell, restart if prompted, then complete Ubuntu setup.
2. Download the **project-raccoon-aot-pc-tool-wsl** Actions artifact from this branch, extract the ZIP to your Windows Downloads folder. Open Ubuntu.
3. Change to the extracted folder using the WSL path (replace YOURNAME and paths with your own). Verify the tool before using it:

   ```sh
   cd "/mnt/c/Users/YOURNAME/Downloads/project-raccoon-aot-pc-tool-wsl"
   sha256sum -c SHA256SUMS.txt
   chmod +x aot_compile
   mkdir -p "$HOME/raccoon-aot"
   ./aot_compile "/mnt/c/Program Files (x86)/Steam/steamapps/common/RESIDENT EVIL 2 BIOHAZARD RE2/re2.exe" "$HOME/raccoon-aot" --caps 0 --tso 3 --jobs 4
   ```

   Use the actual path to your legally owned Steam DX11 non-RT executable. Use the same game version on the phone. Compilation may take a long time and need substantial disk and RAM. Portable ARM64 capability level 0 and strict x86 memory ordering 3 are chosen for initial compatibility; they are not benchmarked optimal. More jobs can increase memory usage.

4. Copy the generated `re2jit-v4-aarch64-aot-c0-t3-*.bin` to your phone privately (keep its original filename). This is executable, game-derived code. Never upload it to GitHub or share it. For example, copy it to your Windows Downloads folder with `cp "$HOME"/raccoon-aot/*.bin /mnt/c/Users/YOURNAME/Downloads/`.
5. Install the new AOT APK alongside the existing edition, then import your own game folder and the AOT bundle via the launcher. The separate package may require a separate game import and save backup; do not uninstall your previous version. Select the SD7 Gen 3 profile. Use stock Vulkan / DXVK 1.9.2 if testing a driver-specific issue.

## Strict mode limitations and diagnostics

There is no CPU lazy-compilation fallback on Android in this branch: matching precompiled code is required, and runtime misses terminate with a diagnostic. The preparation tool attempts known unwind-table functions, direct calls and undiscovered control-flow successors before launch. Indirect targets, exception continuations, unsupported instructions, runtime-generated code and Windows API compatibility can still prevent launch. A complete game is not guaranteed. If a guest address is missing, export the runtime log from the launcher; it can guide a subsequent offline build using the additional `--extra-target 0xADDRESS` option. Only use addresses from your own executable and log. No copyrighted code is included in the build artifacts.

The APK validates the imported cache ABI, executable text hash, image size, CPU capabilities and memory ordering. These checks are not authentication: only import bundles you generated yourself. Build and device testing are separate.
