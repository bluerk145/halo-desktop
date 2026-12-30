# 高德车机版 AIDL 接口：按包名绑定服务，保留全部成员
-keep class com.autonavi.amapauto.aidl.** { *; }

# 通过反射调用的只有系统 API（AudioManager.dispatchMediaKeyEvent），不涉及本项目类，无需额外 keep
-dontwarn android.app.Instrumentation
