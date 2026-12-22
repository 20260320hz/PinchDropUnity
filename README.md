# PinchDrop Unity · PICO Space Pro

用 Unity 6 打开本仓库根目录，进入 Assets/Gallery.unity。默认圣诞客厅。左右箭头切换照片，3D preview 展开采样点云，拖动旋转，Photo 收回。预览可在编辑器中离线运行。

## 头显操作

在 Android 版选择 Open in PICO MR。允许手部、相机与空间相关权限。手机全屏显示 Phone 目录的对应照片，圣诞客厅使用 [Photo.png](Phone/scene-christmas-room/Photo.png)。识别后用右手捏取，移动指尖，再朝前摊开五指。选场景可回到空间菜单。摄像头和手势需要兼容的 PICO 真机。混合版的设备切换和交互尚待真机验收。

## 从 Unity 生成单个 APK

1. Windows 纯英文路径。安装 Unity 6000.3.30f1 和 Android Build Support（含 SDK、NDK 与 OpenJDK），Python 3.12，执行 python -m pip install numpy opencv-python-headless。构建时需要访问 Google Maven、Maven Central 和字节 Volcengine。
2. 在 Unity Hub 添加根目录，切到 Android，点 **PinchDrop → Build APK**。也可用 Unity.exe -batchmode -quit -projectPath <工程绝对路径> -buildTarget Android -executeMethod PinchBuild.Build -logFile build.log。
3. 安装包位于 Native/app/build/outputs/apk/debug/app-debug.apk。调试签名，包名 com.pinchdrop.unitypico。不会覆盖原版。
4. 分步构建可先点 Export Android，然后在 Native 下使用 Java 17 执行 .\gradlew.bat :app:assembleDebug testDebugUnitTest。修改模型后先在根目录执行 python Native/preview.py 更新预览。

## 实现与来源

Unity C# 负责程序入口、相册、选景与可旋转的 3D 预览。每景从模型中按不透明度采样 24000 点，预览使用近似投影。Unity 导出 unityLibrary，Gradle 将其与原生 Spatial SDK 6.2.8 模块打进同一个应用。Unity 通过 Android Intent 传递场景 ID。空间模式使用 Kotlin、OpenCV 和 PICO 原生高斯渲染。编辑器不模拟相机识别或真实捏取。

基于 [UnrealXu/PinchDrop_PSP](https://github.com/UnrealXu/PinchDrop_PSP/tree/29f808bdf58aee7e47f1385dbdf0e92248653b62) 和希彼赫 [PinchDrop](https://github.com/xibihe/PinchDrop)。这是社区改版，包含圣诞客厅、粒子跟手、摊掌释放、场景选择和录制改动。保留原作者声明。仅供非商业使用，详见 [LICENSE](LICENSE) 和 [NOTICE](NOTICE)。照片与第三方素材各自适用原有许可。未包含 ML-SHARP 权重。
