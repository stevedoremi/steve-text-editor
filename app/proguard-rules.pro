# 스티브 에디터는 Kotlin + WebView 만 쓰므로 난독화 규칙이 필요 없다.
# (자바스크립트 다리 메서드는 @JavascriptInterface 라 유지된다.)
-keepclassmembers class com.steve.texteditor.MainActivity$AndroidBridge {
    public *;
}
