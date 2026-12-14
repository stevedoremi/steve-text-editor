# 스티브 에디터 (Steve Editor) — Android APK

`downloads/android-text-editor.html` 을 그대로 담아, 안드로이드의 **공유(Share)** 와
**다른 앱으로 열기(Open with)** 메뉴에 뜨는 실제 앱으로 만든 프로젝트입니다.

| 항목 | 값 |
| --- | --- |
| 앱 이름 | 스티브 에디터 |
| 패키지 | `com.steve.texteditor` |
| minSdk / targetSdk / compileSdk | 24 / 34 / 34 |
| 화면 | `MainActivity` 하나 + `WebView` (`launchMode="singleTask"`) |
| 에디터 본체 | `app/src/main/assets/index.html` (원본 HTML 그대로 + 3가지 훅) |
| APK 산출물 | debug → `app/build/outputs/apk/debug/app-debug.apk` |

## 폴더 구조

```
android-text-editor-app/
├── WORKFLOW_SETUP.md                    # Actions 워크플로우 파일(.yml) 붙이는 방법
├── build.gradle.kts                     # AGP 8.5.2 · Kotlin 1.9.24
├── settings.gradle.kts
├── gradle.properties
├── .gitignore
├── app/
│   ├── build.gradle.kts                 # compileSdk 34, minSdk 24, 릴리스 서명 설정
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml          # 인텐트 필터(런처·열기·공유)
│       ├── assets/index.html            # 에디터 (원본 + __openExternalFile/__handleBack/저장 브리지)
│       ├── java/com/steve/texteditor/MainActivity.kt
│       └── res/                         # 아이콘·테마·문자열
└── tools/inject-android-bridge.py       # 원본 HTML → assets/index.html 로 다시 만들 때
```

## 어디서 열리나 (인텐트 필터)

1. **런처** — `MAIN` / `LAUNCHER`
2. **다른 앱으로 열기** — `ACTION_VIEW`
   - `content://` · `file://` 에서 `text/*`, `application/json`, `application/javascript`,
     `application/xml`, `application/xhtml+xml`, `application/x-yaml`
   - 확장자로도 잡습니다(`pathSuffix`): `.txt .md .markdown .json .js .xml .html .htm .csv .tsv
     .log .css .yml .yaml .ini .conf .kt .java .py .sh .sql .properties`
   - MIME 을 `*/*` 로만 주는 파일 관리자용으로 `*/*` 필터도 두었습니다(우선순위 -1 →
     목록에서 다른 앱 뒤). 이미지·영상·PDF·ZIP 은 열지 않고 "텍스트 파일만 열 수 있습니다" 안내.
3. **공유하기** — `ACTION_SEND`
   - `EXTRA_TEXT` 문자열(`text/plain`)과 `EXTRA_STREAM` 파일(`text/*`, json, xml, js) 모두 지원
   - `ACTION_SEND_MULTIPLE` 은 첫 번째 파일만 엽니다.

## 앱 안에서 달라진 점

| 원본 HTML | APK 안에서 |
| --- | --- |
| 저장 = `blob:` 다운로드 | `AndroidBridge.saveFile(name, content)` → 안드로이드 **저장 위치 선택** 대화상자(UTF-8) |
| (없음) | `window.__openExternalFile(name, content)` — 공유/열기로 들어온 파일을 즉시 열기. 쓰던 내용은 실행취소(Ctrl+Z)로 복구 |
| (없음) | `window.__handleBack()` — 뒤로가기 한 번에 열린 메뉴·줄번호 대화상자·찾기 바만 닫기, 닫을 것이 없으면 앱 종료 |
| `<input type="file">` | `WebChromeClient.onShowFileChooser` → 시스템 파일 선택기 |

`assets/index.html` 은 `tools/inject-android-bridge.py` 로 원본에서 다시 만들 수 있습니다
(원본이 바뀌면 이 스크립트를 다시 실행).

## 빌드 (GitHub Actions)

`main` 에 올리면 debug APK 가 artifact 로, `v1.0.0` 같은 태그를 달면 **GitHub Release** 에
릴리스 APK 가 붙습니다. 저장소에 `gradle-wrapper.jar` 없이 `gradle assembleDebug` 로 빌드합니다.

> ⚠️ **워크플로우 파일은 아직 저장소에 없습니다.** Pickle 의 GitHub 연결에 `Workflows` 권한이
> 없어서 `.github/workflows/build-apk.yml` 을 포함한 푸시가 GitHub 에서 거절됩니다.
> [WORKFLOW_SETUP.md](WORKFLOW_SETUP.md) 의 내용을 GitHub 웹에서 한 번 붙여넣으면 Actions 가
> 켜집니다(권한을 주면 Pickle 이 대신 푸시할 수도 있습니다).

- 워크플로우(붙인 뒤): `.github/workflows/build-apk.yml` — 내용은 [WORKFLOW_SETUP.md](WORKFLOW_SETUP.md)
- artifact 이름: `steve-text-editor-debug-apk` / `steve-text-editor-release-apk`
- 폰에서 받는 법: Actions 실행 → Artifacts → zip 안의 `app-debug.apk`, 또는 Release 페이지의 `.apk`

## 빌드 (내 컴퓨터)

```bash
cd android-text-editor-app
# JAVA_HOME=JDK 17, ANDROID_HOME=Android SDK(platform 34, build-tools 34.0.0)
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle assembleDebug          # 또는 ./gradlew 가 있으면 그쪽으로
```

Android Studio 로 열 때는 `android-text-editor-app` 폴더를 그대로 열면 됩니다.

### 릴리스 서명 (선택)

`KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` 환경변수를 주면 그 키로,
없으면 debug 키로 서명합니다. debug 키로 서명한 릴리스 APK 도 설치·사용은 됩니다
(플레이 스토어 업로드용은 아닙니다).

> **업데이트할 때 주의** — 안드로이드는 서명이 같은 APK 만 덮어 설치합니다.
> GitHub Actions 러너의 debug 키는 실행마다 달라서, 새 빌드를 설치할 때 "앱이 설치되지 않았습니다"
> 가 뜨면 기존 앱을 지우고 설치하면 됩니다. 계속 덮어 설치하려면 위 4개 환경변수에
> 직접 만든 키를 넣어(또는 같은 `debug.keystore` 를 저장소에 고정해) 서명을 일정하게 두세요.

## 설치 후 쓰는 법

1. `app-debug.apk` 를 폰에 옮겨 설치(출처를 알 수 없는 앱 허용 필요).
2. 파일 관리자나 메신저에서 텍스트 파일을 길게 눌러 **공유** 또는 **다른 앱으로 열기** → **스티브 에디터**.
3. 에디터에서 고친 뒤 💾 저장 → 저장 위치를 고르면 그 자리에 UTF-8 로 저장됩니다.

## 알아 둘 점

- 공유/열기로 받는 텍스트는 **8MB 까지** 읽습니다(그 이상은 안내만).
- WebView 는 `file:///android_asset/index.html` 을 엽니다. 문서·설정은 WebView 의
  `localStorage` 에 자동 저장되어 앱을 다시 열어도 남습니다.
- 인터넷 권한은 쓰지 않습니다(오프라인 전용).
