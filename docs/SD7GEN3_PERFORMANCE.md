# Snapdragon 7 Gen 3 performance test R2

Based on the working v0.3.13 compatibility edition. Separate package preserves the existing working install; import your own PC files as before. Stock Vulkan/30 FPS/FSR off remains the baseline. Exact Adreno 720 Turnip R3 remains optional, with the existing driver integrity check. Use 40 FPS on 120 Hz or 45 FPS on 90 Hz if available; 60 FPS is a target, not a benchmark. FPS HUD measures successful DXGI presents, not interpolated or displayed frames.

## Input
- Touch modes: Auto, gamepad On, Keyboard + mouse HUD, Off. Keyboard mode uses WASD movement, swipe raw look, real held left/right mouse buttons and labeled keyboard keys; in-game key bindings may need adjustment. Edit any of the 16 buttons (sticks are fixed), including shoulder size/position. Hardware keyboard uses SDL input; physical mouse is routed to guest Windows input; F8 toggles pointer capture. Test focus changes and simultaneous movement/aim/fire on device.
- 40/45 FPS reduce CPU spin in the frame limiter. No CPU affinity or risky driver tuning. FSR scaling remains the original game option.
- Real frame generation is not implemented. The current DX11/DXVK Native path lacks the integration required for a reliable interpolator; do not confuse FPS caps or FSR upscaling with generated frames.

## Validation
Start with default settings, then compare 40 or 60 FPS, FSR Quality, and Turnip separately. Report successful render FPS, frame pacing, thermals and runtime log. No hardware test claims.
