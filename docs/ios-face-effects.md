# Эффекты на лицах на iPhone: план

Исследовано 25.12.2026. Подробности — на английском, как в отчёте.

## Что сделано

Рвота и радуга подключены к приложению 25.12.2026; как устроено — в [README модуля](../feature/faces/README.md), «На iPhone и iPad».
Чёрная дыра, жвачка и золотая маска подключены тем же путём. 25.12.2026 проверены на симуляторе и на iPad 9 в эфире, на iPhone ещё нет.

| Шаги плана | Состояние |
| --- | --- |
| Рисование 1–3: проба, перевод шейдеров, защита от отставания | сделано |
| Рисование 4: общий порядок проходов | сделано; картинку на настоящем Android после переноса не смотрели |
| Рисование 5–10: Metal, NV12, запас кадров, мост, свёрнутое приложение | сделано, проверено на симуляторе |
| Рисование 11: сцена и цвет | сделано; нужен загруженный симулятор |
| Рисование 12: замер на устройстве | не сделано |
| Лицо 1–9: пакет, 478 точек, мост, модель в приложении | сделано |
| Лицо 10: размер и библиотеки в CI | сделано; TestFlight не пробовали |
| Лицо 11: приватность | PrivacyInfo сделан; ответы в App Store Connect и политика — нет |
| Лицо 12: замер на устройстве | iPad 9 с MediaPipe 1.4.0 — 13 мс и 22 мс; с 1.5.0 не мерили |

Где вышло не по плану:
- MediaPipe 1.5.0 — пять динамических библиотек, а не статика. Приложение тяжелее на 34 МБ, в архиве — на 16 МБ.
- В буферы камеры чип не рисует и не читает из них: копия в свою память и обратно. Так кадр остаётся чистым, даже если чип опоздал, и
  `CVMetalTextureCache` не нужен.
- Metal в симуляторе есть, но только в загруженном.

## Рисование

Use Metal, called from Kotlin/Native (platform.Metal and platform.CoreVideo in iosMain). Do not use OpenGL ES.

The GL port would be the smaller change: all 74 GL functions and every constant the Android code uses are bound for both iOS targets in Kotlin 2.4.21. Two facts rule it out for this app:
- iOS terminates an app that executes OpenGL ES in the background. This app keeps receiving camera frames in the background through picture in picture, so one frame drawn at the moment of minimising would kill the live stream. Metal only returns an error for that command buffer.
- One developer reports that App Review ran his app on a virtual iPhone (iOS 26.5) where EAGLContext is nil; a second report confirms GL is nil and Metal works on virtual iPhones. With GL the reviewer would see no effect, or a crash.

SHADERS. Keep VomitShaders.kt as the only source and generate MSL offline on Windows: NDK glslc, then SPIRV-Cross. I did this in a scratch folder. All 24 programs (12 full, 12 light; 48 stages) translated without errors, about 119 KB of MSL, 23 distinct texts. I could not compile the MSL here; that needs Apple's compiler.

The generator needs four fixes, all found by trying:
1. Change the header to '#version 310 es'.
2. Assign varying locations by name across each vertex/fragment pair. glslc numbers them by declaration order, and in PICTURE and DROP that order differs between stages, so values would silently swap.
3. Put the plain uniforms into one std140 block. Otherwise PICTURE gets buffer(31), above Metal's maximum index of 30. With the block it needs 1 buffer, 5 textures and 5 samplers. SPIRV-Cross --reflect gives the uniform offsets.
4. Use --flip-vert-y on vertex shaders, so row 0 stays the bottom row as in GL and no shader text, scissor or uv changes.

SHARED INTERFACE. Do not share GL calls; share render passes. Move the pass order of VomitArt.kt to commonMain behind a small interface that Android implements with today's VomitGl.kt and iOS with Metal:
- program(name) with set(uniform, floats or ints)
- target(width, height, formats, mipmapped)
- noise texture (RGBA16F with levels, repeat)
- stream(VertexStream, instanced, indices)
- pass(target, start = DISCARD, KEEP or CLEAR(color))
- texture(uniform, texture)
- blend(NONE, ADD, MAX, MIX(share), OVER)
- clip(rect), and clear inside a clip
- drawFull, drawStrip(instances), drawTriangles, drawIndexed
- buildMipmaps(target)
- prepare in portions, and release

THE EXACT GL CALLS IT MUST COVER (74, from VomitArt, VomitGl, HeldFrames, FaceFeed, FaceShader, GlPace):
- Programs: glCreateProgram, glCreateShader, glShaderSource, glCompileShader, glAttachShader, glLinkProgram, glGetProgramiv, glGetShaderInfoLog, glGetProgramInfoLog, glGetActiveUniform, glGetUniformLocation, glUseProgram, glDeleteShader, glDeleteProgram
- Uniforms: glUniform1f, 1i, 1iv, 2f, 3fv, 4fv
- Textures and samplers: glGenTextures, glBindTexture, glActiveTexture, glTexStorage2D, glTexSubImage2D, glTexParameteri, glGenerateMipmap, glPixelStorei, glDeleteTextures, glGenSamplers, glBindSampler, glSamplerParameteri, glDeleteSamplers
- Targets: glGenFramebuffers, glBindFramebuffer, glFramebufferTexture2D, glDrawBuffers, glCheckFramebufferStatus, glInvalidateFramebuffer, glClearBufferfv, glBlitFramebuffer, glViewport, glDeleteFramebuffers
- Vertices: glGenVertexArrays, glBindVertexArray, glDeleteVertexArrays, glGenBuffers, glBindBuffer, glBufferData, glBufferSubData, glDeleteBuffers, glEnableVertexAttribArray, glVertexAttribPointer, glVertexAttribDivisor
- State and drawing: glEnable, glDisable, glColorMask, glScissor, glBlendFunc, glBlendFuncSeparate, glBlendEquation, glBlendColor, glDrawArrays, glDrawArraysInstanced, glDrawElements
- Readback, pace and queries: glReadPixels, glMapBufferRange, glUnmapBuffer, glFenceSync, glClientWaitSync, glDeleteSync, glGetError, glGetString, glGetIntegerv

HeldFrames, FaceFeed, GlPace and the EGL context key stay platform code. FaceShader's show logic (delay, late frames, choice of face) can move to commonMain.

WHERE IT PLUGS IN. OverlayOutput.mixer(_:didOutput:) at HaishinMediaBridge.swift:1155-1174, before inset.apply. It is the first mixer output and already writes into the camera's own pixel buffer before the preview and the encoder see it. Draw the effect into that same buffer, wait for the GPU, then let the second-camera inset and overlays be stamped on top on the CPU as today.

DELAY OF UP TO 4 FRAMES: allowed, done as on Android. Copy each camera frame into our own ring of 5 textures, and draw the older picture into the current buffer, leaving the current timestamp untouched. Do not hold back sample buffers.

### Шаги

1. Probe first, on a branch, one CI run: an iosSimulatorArm64 test in feature/faces that calls MTLCreateSystemDefaultDevice and compiles all generated MSL with newLibraryWithSource. This answers the two things I could not check on Windows: whether the GitHub macos-26 simulator has a Metal device, and whether Apple's compiler accepts the translated shaders. If the device is nil there, compile the same MSL in a workflow step on the runner with xcrun metal, and do pixel checks on a real iPhone.
2. Generator script (Python, run by hand on Windows, tools: NDK glslc plus SPIRV-Cross): read VomitShaders.kt, set '#version 310 es', number varyings by name, gather plain uniforms into one std140 block, translate with --msl --msl-version 20300 and --flip-vert-y for vertex stages, write a Kotlin file in iosMain with the texts, uniform offsets and texture indices.
3. Guard against drift: store a hash of the GLSL texts in the generated file and compare it in an iosTest, so an edited shader without regeneration fails CI.
4. Extract the pass-level interface and move VomitArt's pass order to commonMain. Android implements it with the current VomitGl.kt. Compare frames before and after with lab ShaderRender on an Android phone, so the Android picture is proven unchanged before any iOS drawing.
5. Metal implementation in iosMain: device, queue, pipelines keyed by program, formats and blend mode, targets, noise, a small ring of vertex buffers, one command buffer per frame. Compile pipelines off the frame thread.
6. Copy GL semantics that Metal lacks: keep uniform values per program on the CPU and send the block at each draw; give each upload its own region of the ring, because tone and skin meshes are uploaded and drawn once per face within one frame; clear one film tile with a scissored zero-colour draw, because Metal's load clear ignores the scissor.
7. Camera frame in and out, new code: wrap plane 0 as R8Unorm and plane 1 as RG8Unorm through CVMetalTextureCache with render-target and shader-read usage; convert to RGB with the vertical flip the shaders expect; after the effect write Y and CbCr back. Pick range and matrix the way OverlayStamp does (OverlayStamp.swift, Look.init). Keep the CVMetalTexture objects alive until the command buffer completes.
8. Frame ring: hold the last 5 frames as NV12 planes copied by a blit, not RGBA. At 1080p that is about 16 MB instead of 41 MB.
9. Bridge: a separate Kotlin interface next to MediaBridge, as BridgeSecondCamera is, through which Swift hands Kotlin the pixel buffer pointer and time. OverlayOutput calls it first. Wrap each call in autoreleasepool. On any error leave the frame as it is and end the show.
10. Background: stop the show on willResignActive or didEnterBackground, wait until the last command buffer is scheduled, and treat MTLCommandBufferError.notPermitted as the end of the show. Same for OverlayOutput being moved to a new mixer when the second camera is switched.
11. Tests: port one golden scene to the simulator (if step 1 finds a device), render at fixed times with the VomitGolden face and check pixels in the mouth, stream and untouched corner. Add a colour test: with the effect amount at zero, NV12 in and out must match within a small tolerance.
12. Measure on a real iPhone via TestFlight: GPUEndTime minus GPUStartTime, and total wait per frame, at 1080p30 in full and light variants. Feed the result into LateFrames as GlPace does on Android.

### Риски

- Drawing with Metal straight into the camera's NV12 buffer is not confirmed by any source I found. CPU writes into the same buffers already work in this app. If the texture cache refuses render-target usage, render into own NV12 pixel buffers and copy the planes back, or use plan B with a fan-out output.
- Metal may be missing in the CI simulator. Then pixels cannot be tested automatically and the first real picture is seen only on an iPhone through TestFlight. Step 1 settles this before the large work.
- Waiting for the GPU blocks the mixer actor, which also forwards audio. If a frame takes most of the 33 ms, camera buffers queue up without limit. Needs a hard time budget, the light variant, and LateFrames ending the show, all fed by measured GPU time.
- No iPhone performance figure exists. Older supported phones such as A11 with iOS 16 may need the light variant at 1080p30.
- Moving the pass order out of VomitArt.kt touches working Android code. Compare rendered frames before and after on a phone. The faces worktree also has uncommitted edits from another session in FaceShader.kt, FaceTracker.kt and FrameDelay.kt; agree with it first.
- Colours: converting NV12 to RGB and back clips values outside the nominal range and resamples colour, so the whole picture could shift slightly when the effect starts. Mitigation: write back only the changed rectangles, or check with the identity test in step 11.
- Row order: the shaders expect row 0 at the bottom, camera buffers have it at the top. The flip belongs only in the two conversion passes; a mistake shows as liquid flowing up.
- Metal compiles with fast maths by default, which can differ from Android in edge cases such as exp, log and division near zero. If the picture differs, turn it off in MTLCompileOptions.
- Generated shader text can fall behind the GLSL. The hash test in step 3 covers it.
- In the picture-in-picture window the effect cannot be drawn at all. The show must end cleanly and the stream continue with the plain camera picture.

### Отброшено

- OpenGL ES 3.0 from Kotlin/Native with the current GL code behind a thin GL interface: smallest change and the bindings are complete, but iOS kills the app for GL work in the background while this app streams in the background, EAGLContext is reported nil on virtual iPhones used in review, the simulator draws it on the CPU, and the API is deprecated. It would also need the same new NV12 in and out code as Metal.
- Hand-written MSL port: 12 programs of dense shader code kept twice. The offline translation gives the same maths from one source.
- Translating GLSL on the phone at run time (glslang and SPIRV-Cross inside the app): two C++ libraries to build and link for iOS, for texts that never change after the build.
- ANGLE (OpenGL ES over Metal): would keep the GL code unchanged, but it needs a self-built or prebuilt xcframework from Chromium tooling plus a cinterop, adds to the app size, and gives nothing that translated shaders do not.
- A shared interface made of GL calls implemented on top of Metal: Metal has no bound state, no per-program uniforms and no scissored clear, so it would mean writing a small GL emulator. Pass-level operations are fewer and fit both.
- HaishinKit's offscreen mode or its VideoEffect: per the comment in OverlayStamp.swift it gave 10 fps instead of 24 on iPhone 16 Pro because it follows the display, not the camera.
- Delivering a new sample buffer from our own pool instead of writing into the camera buffer: a mixer output cannot replace the frame for the outputs after it, so preview and stream would have to be re-wired behind a fan-out. Keep as plan B if drawing into camera buffers fails.
- Holding the camera's own buffers, or shifting timestamps, for the 4-frame delay: the first can stop capture, the second fights ForwardOnlyOutput and the encoder's lag check.

### Факты

- Camera frames reach our code through MediaMixerOutput. OverlayOutput is added first; the stream output is added later on connect. Outputs are called one after another in that order with the same CMSampleBuffer object, so what the first one writes into the pixel buffer is seen by the encoder. The preview is fed by OverlayOutput itself: the same buffer, or, when the front camera is mirrored and an overlay is shown, its own copy with the overlay stamped back to front. So anything drawn into the camera frame must come before ownForScreen. — iosApp/Bondcast/HaishinMediaBridge.swift:378-382, 886, 1154-1174; HaishinKit 2.3.3 Sources/Mixer/MediaMixer.swift:507-513
- The callback runs in a Task on the MediaMixer actor (Swift cooperative pool), not on the main thread and not on the capture queue. The capture queue only yields into an AsyncStream. The same actor forwards audio, so blocking it also delays audio delivery to the outputs. — HaishinKit 2.3.3 Sources/Mixer/MediaMixer.swift:8, 489-520; VideoCaptureUnit.swift (videoMixer didOutput yields)
- That AsyncStream is unbounded, so if drawing is slower than the frame interval, camera buffers queue up instead of being dropped. — HaishinKit 2.3.3 Sources/Util/AsyncStreamedFlow.swift, default bufferingPolicy .unbounded; VideoCaptureUnit.swift uses the default
- The mixer runs in passthrough mode by default: the camera buffer goes through as it is. The bridge never switches it to offscreen. — HaishinKit 2.3.3 Sources/Mixer/VideoMixerSettings.swift:30, VideoMixer.swift; HaishinMediaBridge.swift read in full, no mode change found
- Pixel format is 8-bit bi-planar 4:2:0. HaishinKit's constant is video range and it never sets videoSettings on the output, so the device's native format arrives; OverlayStamp accepts both video range and full range and reads the YCbCr matrix from the buffer. — HaishinKit 2.3.3 Sources/Mixer/VideoDeviceUnit.swift:23; iosApp/Bondcast/OverlayStamp.swift (Look.init)
- Frames arrive upright and landscape: rotation is done by the capture connection's videoOrientation, 1920x1080 or 1280x720. They are not mirrored; the front camera is mirrored only on the preview layer, together with the frame. So the effect needs no turning code like Android's ShaderEffect. — HaishinMediaBridge.swift:280-283, 1031-1066; PreviewView.swift turn; VideoDeviceUnit.swift videoOrientation
- Existing overlays are composed on the CPU by writing into the camera buffer's Y and CbCr planes: first the second-camera inset, then the overlay picture. So a GPU effect must be finished before inset.apply runs. — HaishinMediaBridge.swift:1168-1174; OverlayStamp.swift apply/blend; InsetPicture.swift apply
- Holding camera buffers is not safe: comments in the repo say the camera has only a few buffers and a held one stops capture. Hence our own copies for the 4-frame delay. — iosApp/Bondcast/InsetPicture.swift:8-9; PreviewView.swift:33
- On Android the delayed picture is drawn into the current output frame with the current time, so timestamps do not move. Maximum delay is 4 frames, held in 5 textures. — feature/faces/src/androidMain/.../FaceShader.kt (Part.draw), HeldFrames.kt SLOTS, commonMain FrameDelay.kt MOST = 4
- Outputs downstream assume time only moves forward: ForwardOnlyOutput drops frames whose time steps back by less than 0.5 s. Keeping the current timestamp avoids that. — iosApp/Bondcast/ForwardOnlyOutput.swift
- The repo uses Kotlin 2.4.21. In its distribution platform.gles3, platform.EAGL, platform.CoreVideo and platform.Metal exist for ios_arm64 and ios_simulator_arm64 (also present in 2.5.0). — build-logic/gradle/libs.versions.toml:2; ~/.konan/kotlin-native-prebuilt-windows-x86_64-2.4.21/klib/platform/{ios_arm64,ios_simulator_arm64}
- All 74 GL functions and all GL constants used by the Android files are present in platform.gles3 on both targets. CVOpenGLESTextureCacheCreate, CreateTextureFromImage, GetName and Flush are present too, as are the CVMetalTextureCache functions. — klib dump-metadata of OpenGLES3, EAGL and CoreVideo for both targets, compared name by name with a script
- The Metal calls needed are bound: MTLCreateSystemDefaultDevice, newLibraryWithSource (also asynchronous), newRenderPipelineStateWithDescriptor, setVertexBytes, setFragmentBytes, setScissorRect, setBlendColorRed, drawPrimitives with instances, drawIndexedPrimitives, generateMipmapsForTexture, addCompletedHandler, waitUntilScheduled, waitUntilCompleted, MTLBlendOperationMax, MTLBlendFactorBlendAlpha, MTLPixelFormatRGBA16Float. — klib dump-metadata of org.jetbrains.kotlin.native.platform.Metal, 2.4.21, functions read from ios_simulator_arm64, constants from ios_arm64
- iOS terminates an app that makes OpenGL ES calls in the background, or whose earlier commands reach the GPU while it is in the background. — https://developer.apple.com/library/archive/documentation/3DDrawing/Conceptual/OpenGLES_ProgrammingGuide/ImplementingaMultitasking-awareOpenGLESApplication/ImplementingaMultitasking-awareOpenGLESApplication.html (retired Apple guide)
- With Metal, a command buffer submitted in the background is not executed and returns MTLCommandBufferError notPermitted; the page describes an error, not termination. — https://developer.apple.com/documentation/metal/preparing-your-metal-app-to-run-in-the-background
- This app does keep camera frames coming in the background: multitasking camera access is enabled and picture in picture runs during a stream. — HaishinMediaBridge.swift:243-248 (isMultitaskingCameraAccessEnabled) and startPictureInPicture
- (не проверено) OpenGL ES still works on recent iOS on real devices (reports for iOS 26 and iPadOS 26.1). One project checked that the iOS 27.2 SDK still ships it. It has been deprecated since iOS 12, and I found no removal date. — https://developer.apple.com/forums/thread/809362 ; https://github.com/yuroyami/KiteCanvas/issues/85 ; https://developer.apple.com/forums/thread/796543 (community answer). Developer reports, not Apple statements
- (не проверено) One developer reports that his app crashed in App Review because review used a virtual iPhone (iPhone99,7, iOS 26.5) where EAGLContext is nil. A separate report confirms that on virtual iPhones all EAGLContext initialisers return nil while Metal works. — https://github.com/mono/SkiaSharp/issues/4891 ; https://github.com/Lakr233/vphone-cli/issues/793. Read directly; not confirmed by Apple
- (не проверено) In the iOS simulator OpenGL ES is drawn on the CPU by Apple's software renderer (about 1.8 s per frame for one 3D scene in the iOS 27 simulator). Apple's forum also lists reports of glDrawElements crashes on Apple Silicon simulators; I saw only the thread titles and summaries, the pages would not load. — https://github.com/Blotch-Smart-Frames/AngularLynx/issues/238 ; https://developer.apple.com/forums/tags/opengl-es (threads 756598, 803483)
- What the Android code needs beyond plain ES 3.0: drawing and blending into RGBA16F (GL_EXT_color_buffer_half_float, GL_EXT_color_buffer_float or ES 3.2), and optionally GL_KHR_parallel_shader_compile. It also uses two colour outputs at once, MAX blending, constant blend colour, instancing, and mipmaps on RGBA8. — VomitGl.kt canDrawHalfFloat; VomitArt.kt:108-109, 300, 324, 355; prepareSized
- (не проверено) On iPhone OpenGL ES a third-party capture for A13 lists GL_EXT_color_buffer_half_float. I found nothing on GL_KHR_parallel_shader_compile there. — Web search summary of https://www.scribd.com/document/607045229/GLTools-iPhone-13-Pro-Max, document not opened
- (не проверено) In Metal, R8Unorm, RG8Unorm, RGBA8Unorm and RGBA16Float can be filtered, drawn into and blended on Apple GPU families 3 and later (A10 and up), with 8 colour targets, 31 buffer and 16 sampler slots per function. — https://developer.apple.com/metal/Metal-Feature-Set-Tables.pdf, October 23 2026. Text extraction scrambled the table; the R8, RG8 and RGBA8 rows and the 8 targets read clearly, the RGBA16Float row and the 31/16 limits I matched by layout
- All 24 shader programs translate from the repo's GLSL to MSL 2.3 with no errors, using NDK 29 glslc (shaderc v2022.3) and SPIRV-Cross 1.4.370, once the four generator fixes are applied. Without the uniform block PICTURE lands on buffer(31). — My run in the scratch folder on VomitShaders.kt from the working tree
- (не проверено) The generated MSL has not been compiled by Apple's Metal compiler, and I have no GPU timing for this effect on any iPhone. — No Mac or iPhone available in this task
- (не проверено) CI runs on the macos-26-arm64 image with Xcode 26.6.0. Whether MTLCreateSystemDefaultDevice returns a device in its simulator is unknown: an old runner issue says nil, and one project deliberately switches simulator Metal off. — gh run 51609138308 log; https://github.com/actions/runner-images/issues/1779 (search summary only); https://github.com/donfuldauer/kggml/pull/275
- The minimum iOS version of the app is 16.0. HaishinKit is pinned as 'up to next minor from 2.3.3'; I read 2.3.3, and no Package.resolved is in the repo, so CI may build a later 2.3.x. — iosApp/Bondcast.xcodeproj/project.pbxproj:265, 289, 389-396

## Поиск лица

Use Google's own MediaPipeTasksVision 1.5.0 through Swift Package Manager, on the CPU delegate, with the project's existing faces.task, behind a thin Swift class that implements a small Kotlin interface.

Why: it is the only option that gives the same 478 points with depth, the same far-range detector, several faces and any camera, with no model maths to write. It is also already half-prepared in the repo: iosApp/Faces/Package.swift, FaceFinder.swift, an XCTest and .github/workflows/ios-faces.yml. That probe has never run on CI, and against the current API its Swift will not compile, so it needs repair (see steps).

Version: 1.5.0 over 1.4.0. In 1.4.0 the Common part is one dynamic framework containing every task plus the LiteRT-LM engine. In 1.5.0 it is split by domain, and the Vision product does not list the language-model runtime. 1.5.0 is one week old, so CI must confirm it; the step back is `exact: "1.4.0"`. Never go below 1.2.3: before it, VIDEO mode on iOS did no tracking. Do not use CocoaPods: deprecated, frozen at 1.0.x, and it has that VIDEO bug.

Plumbing: Kotlin interface plus Swift implementation, exactly like MediaBridge. Not cinterop: Kotlin's docs require a Mac once a module has cinterop dependencies, which would break the Windows klib check. The landmark table and mesh assembly move to commonMain so both platforms share them.

Fallback: the same two .tflite models run by LiteRT's plain C runtime (LiteRT-Swift 2.5.0, product `TensorFlowLite` / binary `TensorFlowLiteC`), with detector decoding, face crop and landmark mapping written once in Kotlin commonMain. I downloaded and inspected this binary. Use it if the MediaPipe package will not link, is rejected by App Store upload, is too large, or its built-in Google telemetry is unacceptable. Do not start with it: it means rewriting MediaPipe's pre- and post-processing and matching Android's result.

Apple Vision is only an emergency degraded mode. ARKit is not usable here.

### Шаги

1. Repair the probe. In iosApp/Faces/Package.swift set MediaPipe to `exact: "1.5.0"` and swift-tools-version to match what Xcode 26 needs. In FaceFinder.swift: `FaceLandmarkerOptions` is now a struct, so `let options` followed by mutation does not compile (use `var` or the full initialiser), and the delegate is `.cpu`, not `.CPU`.
2. Return the whole mesh instead of 11 points: for each face write 478 * 3 floats (x * width, y * height, z * width), the same as `toFace` in MediaPipeFaceFinder.kt. The present Swift returns 22 numbers per face, so `Face.hasMesh` would be false and FaceShader's `chosen` rule would drop the face.
3. Match Android's settings: video mode, numFaces = 4 (FaceShader.MAX_FACES), CPU, model input 960 px on the long side (FaceFeed.LONG_SIDE; the Swift probe uses 1280). Keep numFaces above 1: with exactly 1, MediaPipe turns on its own landmark smoothing, which would add to FaceTracker's and make the two platforms differ.
4. Move the `MESH` table (FacePart to point number) and the `toFace` logic from androidMain to commonMain as a function that takes a FloatArray of 1434 numbers. Cover it with a common test.
5. Add a Kotlin interface next to MediaBridge in app-ios, for example `FaceBridge { fun find(frame: COpaquePointer, timeMs: Long, points: COpaquePointer, maxFaces: Int): Int; fun close() }`. `frame` is the CVPixelBuffer, `points` is memory owned by Kotlin that Swift fills, the result is the number of faces or -1. This follows the raw-pointer precedent of `setOverlay` and avoids converting thousands of numbers one by one. Pass the Swift object into `BondcastApp.onLaunch` beside the media bridge.
6. Put the 'one frame at a time, skip if busy, own thread' rule of FaceModel.kt into commonMain, so iOS only supplies the call. The entry point for frames is OverlayOutput in HaishinMediaBridge.swift, which already sees every camera frame before preview and stream get it. The model must see an upright face, so take account of the orientation applied by the mixer.
7. Ship the model once: a build phase or the package resource copies feature/faces/src/androidMain/assets/faces.task into the app bundle. The workflow and .gitignore already do this for the package.
8. Add the local package iosApp/Faces to Bondcast.xcodeproj as an XCLocalSwiftPackageReference with one product dependency, next to the three HaishinKit products. Only this Swift package imports MediaPipe, so replacing it with the fallback touches one file.
9. Push the branch and get ios-faces.yml green on the simulator: mesh found, 478 points, points on the eyes and lips, depth of the nose tip in front of the ears. Compare the same picture with numbers recorded on Android.
10. In CI make a Release device build and print: the app size with and without the package, the contents of Bondcast.app/Frameworks, and CFBundleVersion of every framework in it. Fail if the key is missing. Then do one TestFlight upload before building anything else on top.
11. Update PrivacyInfo.xcprivacy, the App Store privacy answers and the privacy policy for the data MediaPipe's own manifest declares, and add the licence notices.
12. Measure on a real iPhone during a 1080p30 stream: model time (median and p95), analyses per second, heat after several minutes. If it falls behind, lower numFaces first, then the input size.
13. Only if a gate in steps 9 to 11 fails: replace the inside of the Swift package with TensorFlowLite and write the detector and crop logic in commonMain. The Kotlin interface stays.

### Риски

- App Store upload may still be rejected (issue #6367 is open). Check CFBundleVersion of every embedded framework in CI and try TestFlight early, because a simulator run will not show this.
- Size is unknown. The Vision product still carries every vision task, the GPU runtime and possibly OpenCV. Measure the app before and after in a Release build and decide on a limit then.
- 1.5.0 is a week old and has just gone back from a dynamic to static layout. The dynamic layout was introduced to cure duplicate registration in hosted test bundles, so such problems may return. Step back to 1.4.0 if linking or start-up fails.
- If 1.4.0 is used, the app must find a dynamic framework at start. The project sets LD_RUNPATH_SEARCH_PATHS only for iphoneos, so a simulator run of the app would need the same setting.
- Speed: about 20 ms for one face on an iPhone 11 without a stream leaves little room. With up to 4 faces the detector also runs whenever fewer than 4 are tracked. Expect fewer than 30 analyses a second on old phones; FaceTracker and frame holding must cover the gaps.
- Google telemetry cannot be switched off in the prebuilt library, and the app's privacy manifest now says nothing is collected. The App Store answers and policy must change before release. The Android version uses the same vendor library, so check its policy too.
- The model needs an upright face. If the mixer delivers a landscape frame while the phone is held upright, faces will be missed; test all four orientations and both cameras.
- Simulator tests prove points and linking, not speed, heat or real camera formats. A real iPhone is needed for those.
- SPM clones the MediaPipe repository (GitHub reports about 616 MB). If CI becomes slow, list the same binaryTargets with their checksums directly in iosApp/Faces/Package.swift. I have not tried this.
- This network cannot reach dl.google.com at present, so nothing about the iOS binaries can be checked locally; only CI can do it.

### Отброшено

- MediaPipe through CocoaPods: deprecated, frozen at 1.0.x with the broken VIDEO mode, and it would add a second dependency system beside SPM.
- MediaPipe C API through Kotlin cinterop: it needs a Mac to compile the module and breaks the Windows klib check. The Swift class is a small file.
- MediaPipe GPU delegate: no clear gain in the iPhone 11 measurement, slower on the test Android phone, and it competes with the effect's own drawing.
- LiteRT with own processing as the first choice: the runtime is fine and verified, but the detector decoding, overlap removal, rotated crop, tracking and mapping back must be rewritten and matched to Android. Keep it as the fallback.
- Core ML conversion: I found no direct route from .tflite, so it means a model conversion project plus the same hand-written processing, and a risk that points differ from Android.
- Apple Vision fitted onto the canonical mesh: 76 flat points without depth. Skin around the mouth, chin runs and head turn would be guessed, so it would not look the same as Android. Speed was not measured. Only worth it as a no-dependency emergency mode with a simpler effect.
- ARKit face mesh: front camera only, takes the camera away from HaishinKit's capture session, and uses a different mesh whose points would have to be mapped to MediaPipe's.
- Community mirror paescebu/SwiftTasksVision: its author marks it deprecated in favour of the official package, and it stops at 0.10.21.

### Факты

- The effect needs the full mesh, not a few points. It uses points 0-467 for skin and lip tone, plus named sets: inner lip ring (20 points), lip corners, lower lip, chin, face oval, cheeks 205/425, and depth at the ears, chin and forehead for head axes. Points 468 and 473 (irises) are used only for the eye positions in FacePart. — feature/faces/src/commonMain/kotlin/n7/bondcast/faces/FaceMesh.kt; VomitFace.kt:269-323, 361-416; VomitMouth.kt:17-37, 144-157; VomitUniforms.kt:33-34; androidMain MediaPipeFaceFinder.kt MESH table
- Depth in the shared code is MediaPipe's z multiplied by the frame width. — feature/faces/src/androidMain/kotlin/n7/bondcast/faces/MediaPipeFaceFinder.kt:84-85
- The repo already contains an iOS probe: a Swift package BondcastFaces pinned to MediaPipe `exact: "1.4.0"`, a FaceFinder class, tests on a test picture, and a separate workflow. It is not referenced from Bondcast.xcodeproj. — iosApp/Faces/Package.swift; iosApp/Faces/Sources/BondcastFaces/FaceFinder.swift; .github/workflows/ios-faces.yml; iosApp/Bondcast.xcodeproj/project.pbxproj:388-415
- The probe has no successful CI run. The only recorded run failed in 0 seconds because of a workflow file problem, and there is no local origin/faces ref. — gh run list --workflow ios-faces.yml; https://github.com/i30mb1/Bondcast/actions/runs/51632983705; commit f1ed7c18 later repaired the file
- The probe's Swift does not match the source at tag v1.4.0: FaceLandmarkerOptions is a `public struct` (the probe mutates a `let`), and Delegate cases are lowercase `.default`, `.cpu`, `.gpu`, `.npu` (the probe uses `.CPU`). 1.5.0 has the same shapes. Judged by reading, not by compiling. — https://raw.githubusercontent.com/google-ai-edge/mediapipe/v1.4.0/mediapipe/tasks/ios/vision/face_landmarker/sources/FaceLandmarkerOptions.swift ; .../tasks/ios/core/sources/BaseOptions.swift ; iosApp/Faces/Sources/BondcastFaces/FaceFinder.swift
- The latest MediaPipe release is v1.5.0 (18.12.2026); v1.4.0 is from 11.12.2026. Android here uses 1.4.0. The model file is the same, so the two versions need not be equal. — https://github.com/google-ai-edge/mediapipe/releases ; libs.versions.toml (mediapipe = "1.4.0")
- SPM is the official channel. Package.swift exists in tags from v1.1.0; it needs swift-tools 6.2, iOS 15+, and uses binaryTargets hosted at dl.google.com/cpdc/<date>/. The app targets iOS 16 and CI uses Xcode 26, so both fit. — https://raw.githubusercontent.com/google-ai-edge/mediapipe/v1.5.0/Package.swift (identical on master); iosApp/Bondcast.xcodeproj/project.pbxproj:265; .github/workflows/ios.yml
- CocoaPods: MediaPipeTasksVision ended at 1.0.1 (11.11.2026), marked deprecated in favour of SPM and pointing at the 1.0.0 archive. The pods needed -force_load of a separate graph library. — https://cdn.jsdelivr.net/cocoa/Specs (podspecs 1.0.0 and 1.0.1); https://trunk.cocoapods.org/api/v1/pods/MediaPipeTasksVision
- In 1.4.0 MediaPipeTasksCommon is a dynamic xcframework holding all C/C++ tasks (vision, text, audio), OpenCV and the LiteRT-LM CPU engine. In 1.5.0 the dynamic rule is gone and the Vision product consists of Vision, Common, Runtime, GpuRuntime, GraphRuntime and a small privacy target, without LmRuntime. — mediapipe/tasks/ios/BUILD at v1.4.0 lines 94-190 and at v1.5.0 lines 92-175; Package.swift at both tags
- Default xcframework slices are arm64 device and arm64 simulator (no x86_64). ios-faces.yml already builds with ARCHS=arm64. — mediapipe/tasks/ios/ios_build_rules.bzl v1.4.0:193-196 and v1.5.0; .github/workflows/ios-faces.yml:41
- The binaries could not be downloaded from this computer, so their size and contents are UNKNOWN to me. dl.google.com answers 404 here for everything tried, including old pods and the Android SDK index, which points to this network, not to one release. Another user reports verifying the 1.4.0 zips against their checksums (comment of 23.12.2026). — curl checks from this machine; https://github.com/google-ai-edge/mediapipe/issues/6439
- For the 1.0.1-era package, App Store upload failed with error 90056 because static MediaPipe frameworks were copied into the app without CFBundleVersion. The issue is still open; the workaround is a script that adds the key and signs again. — https://github.com/google-ai-edge/mediapipe/issues/6367
- (не проверено) The build rules at v1.4.0 and v1.5.0 do write CFBundleVersion into the framework Info.plist, so the upload problem is probably gone. No one confirms this in the issue, and I could not open the shipped files. — https://raw.githubusercontent.com/google-ai-edge/mediapipe/v1.5.0/mediapipe/tasks/ios/ios_build_rules.bzl lines 55-64; same at v1.4.0 line 61
- Before 1.2.3, VIDEO mode of Face Landmarker on iOS behaved exactly like IMAGE mode (no tracking). Fixed in 1.2.3, SPM only. — https://github.com/google-ai-edge/mediapipe/issues/6393 (comments of 04.11 and 16.11.2026)
- MediaPipe smooths landmarks itself only when numFaces is exactly 1. With more faces it does not, so FaceTracker's smoothing is the only one. — mediapipe/tasks/cc/vision/face_landmarker/face_landmarker_graph.cc v1.4.0:462-473
- Speed on an iPhone 11 (third-party measurement, MediaPipe 1.2.2, one face, 320x320 BGRA input, stock model, 15 calls a second, no camera or encoder running): CPU mean about 20 ms, p95 about 21 ms; GPU mean 18-22 ms. This barely fits a 33 ms frame. Our case adds up to 4 faces, the larger far-range detector and a live 1080p encoder, and is not measured. — https://github.com/google-ai-edge/mediapipe/issues/6393 (comment by mollacode, 08.11.2026)
- MPImage accepts a CVPixelBuffer only as 32BGRA or OneComponent32Float and converts it on the CPU to RGBA. The camera path here is NV12, so a small BGRA copy is needed; the probe already makes one with VTPixelTransferSession. — mediapipe/tasks/ios/vision/core/sources/MPImage.swift v1.4.0; iosApp/Bondcast/OverlayStamp.swift:77-78; iosApp/Faces/Sources/BondcastFaces/FaceFinder.swift
- MediaPipe's privacy manifest ships in the SPM package. It declares collection of Performance Data and Other Diagnostic Data for analytics (not linked, no tracking) and file timestamp, boot time and disk space APIs. The app's own manifest currently declares no collected data. — https://raw.githubusercontent.com/google-ai-edge/mediapipe/v1.5.0/Sources/MediaPipeTasksCommon/PrivacyInfo.xcprivacy ; iosApp/Bondcast/PrivacyInfo.xcprivacy
- Google's prebuilt libraries send usage telemetry with no opt-out API; Google says no input data is ever sent, and only a build from source contains no-op loggers. The iOS code passes bundle id, app version and OS version to the library. — https://github.com/google-ai-edge/mediapipe/issues/6291 and /6397; BaseOptions.swift v1.4.0 (HostTelemetry)
- faces.task holds a far-range detector (input 192x192x3, outputs 2304x16 and 2304x1, 1.08 MB), a landmark model (input 256x256x3, outputs 1434 = 478*3 numbers plus two scores, 2.55 MB) and a blendshape model (0.96 MB) not needed here. File size 4.6 MB. — feature/faces/src/androidMain/assets/faces.task, parsed locally
- Fallback runtime: LiteRT-Swift v2.5.0 (17.12.2026) offers SPM product `TensorFlowLite` over TensorFlowLiteC.xcframework.zip, 12,429,874 bytes, from GitHub Releases; the checksum matches. The simulator slice is a static library, arm64 only; the device file is a fat binary with arm64 and arm64e. I saw no Info.plist inside the frameworks and no privacy manifest in the zip. — https://raw.githubusercontent.com/google-ai-edge/LiteRT-Swift/v2.5.0/Package.swift ; https://github.com/google-ai-edge/LiteRT/releases/tag/v2.5.0 ; zip inspected locally
- The LiteRT-Swift package leaves out the Core ML and Metal delegates of the classic interpreter, so the fallback runs on the CPU (XNNPACK header is present). — https://raw.githubusercontent.com/google-ai-edge/LiteRT-Swift/v2.5.0/Package.swift (exclude list and comment); xnnpack_delegate.h in the zip
- Kotlin's documentation says a Mac is still required when the library or its dependent modules have cinterop dependencies or CocoaPods integration. The project relies on klib compilation on Windows (kotlin.native.enableKlibsCrossCompilation=true, Kotlin 2.4.21). — https://kotlinlang.org/docs/multiplatform/multiplatform-publish-lib-setup.html ; gradle.properties:36 ; libs.versions.toml:2
- The project has no cinterop .def files and no own xcframeworks. Its only external iOS dependency is HaishinKit through SPM (from 2.3.3, up to next minor), hidden behind the Kotlin interface MediaBridge. Shared is a static framework. — iosApp/Bondcast.xcodeproj/project.pbxproj:388-415; app-ios/src/iosMain/kotlin/n7/bondcast/ios/MediaBridge.kt; build-logic/android/src/main/kotlin/convention.ios-app.gradle.kts
- Apple Vision's face landmarks request has a 76-point constellation (revision 3, iOS 13+). Its landmark regions are documented as 2D geometry, with no depth. — https://developer.apple.com/documentation/vision/vndetectfacelandmarksrequestrevision3 ; .../vnrequestfacelandmarksconstellation/constellation76points ; .../vnfacelandmarkregion2d
- ARKit face tracking works only with the front camera, within 3 metres, and the ARSession controls the device's camera itself. Several faces are possible up to supportedNumberOfTrackedFaces. Since iOS 14 it needs the Neural Engine; TrueDepth was required only on iOS 13 and earlier, so 'TrueDepth only' in the task is outdated. — https://developer.apple.com/documentation/arkit/arfacetrackingconfiguration ; https://developer.apple.com/documentation/arkit/arsession
- (не проверено) Running ARSession together with the app's own AVCaptureSession would interrupt one of them. Apple documents an interruption for a camera taken by another capture session, but I found no page naming this exact pair. — https://developer.apple.com/documentation/avfoundation/avcapturesession/interruptionreason/videodeviceinusebyanotherclient
- (не проверено) coremltools lists TensorFlow 1.x and 2.x among its sources; in the README lines I read there was no .tflite converter. The one community conversion found is the old 468-point model made with coremltools 3.4. — https://github.com/apple/coremltools (README) ; https://github.com/gouthamvgk/facemesh_coreml_tf
- Google states the libraries, .task bundles and model weights may be used and redistributed commercially. A list of third-party notices for the iOS binaries is still being requested. — https://github.com/google-ai-edge/mediapipe/issues/6446 ; /6438 ; /6439

