# GitHub Actions 워크플로우 붙이기 (한 번만 하면 됩니다)

`main` 에 소스는 올라가 있지만, **Actions 빌드 워크플로우 파일은 저장소에 아직 없습니다.**
Pickle 의 GitHub 연결에 `Workflows` 권한이 없어서, `.github/workflows/build-apk.yml` 을
포함한 푸시가 GitHub 에서 거절되기 때문입니다(`refusing to allow a GitHub App to create or
update workflow ... without workflows permission`).

GitHub 웹에서 1분이면 붙일 수 있습니다.

## 방법 1 — 웹에서 새 파일로 붙여넣기 (권장)

1. 아래 주소를 엽니다 (파일 이름까지 미리 정해진 링크):
   https://github.com/stevedoremi/steve-text-editor/new/main/.github/workflows
   - 파일 이름 칸에 `build-apk.yml` 을 입력합니다.
2. 본문 칸에 아래 코드 블록 **전체**를 그대로 붙여넣습니다.
3. 오른쪽 위 **Commit changes** → `Commit directly to the main branch` → **Commit changes**.

붙여넣을 내용:

```yaml
name: Build APK

# main 에 올리면 debug APK, v1.2.3 같은 태그를 달면 릴리스 APK 까지 만들어 준다.
on:
  push:
    branches: [ main ]
    tags: [ 'v*' ]
  workflow_dispatch:

permissions:
  contents: write

jobs:
  build:
    name: 스티브 에디터 APK
    runs-on: ubuntu-latest
    timeout-minutes: 30

    steps:
      - name: 소스 받기
        uses: actions/checkout@v4

      - name: JDK 17 준비
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'

      # gradle-wrapper.jar 를 저장소에 넣지 않아도 되도록 Gradle 8.7 을 직접 설치한다.
      - name: Gradle 8.7 준비
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.7'

      - name: Android SDK 준비 (platform 34 · build-tools 34.0.0)
        run: |
          SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/usr/local/lib/android/sdk}}"
          echo "ANDROID_SDK_ROOT=$SDK_ROOT" >> "$GITHUB_ENV"
          echo "ANDROID_HOME=$SDK_ROOT" >> "$GITHUB_ENV"
          SDKMANAGER="$(ls "$SDK_ROOT"/cmdline-tools/*/bin/sdkmanager 2>/dev/null | head -n 1)"
          if [ -n "$SDKMANAGER" ]; then
            yes | "$SDKMANAGER" --sdk_root="$SDK_ROOT" --licenses > /dev/null 2>&1 || true
            "$SDKMANAGER" --sdk_root="$SDK_ROOT" "platform-tools" "platforms;android-34" "build-tools;34.0.0" > /dev/null 2>&1 \
              || echo "SDK 패키지를 새로 설치하지 못했습니다. 이미지에 들어 있는 SDK 를 그대로 씁니다." >&2
          else
            echo "sdkmanager 를 찾지 못했습니다. 이미지에 들어 있는 SDK 를 그대로 씁니다." >&2
          fi
          echo "sdk.dir=$SDK_ROOT" > local.properties
          gradle --version

      - name: Debug APK 빌드
        run: gradle assembleDebug --no-daemon --stacktrace

      - name: Debug APK 확인
        run: |
          ls -l app/build/outputs/apk/debug/
          test -f app/build/outputs/apk/debug/app-debug.apk

      - name: Debug APK 올리기
        uses: actions/upload-artifact@v4
        with:
          name: steve-text-editor-debug-apk
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
          retention-days: 90

      # ---------- 태그(v*)를 달았을 때만: 릴리스 APK + GitHub Release ----------
      - name: Release APK 빌드 (태그)
        if: startsWith(github.ref, 'refs/tags/')
        run: gradle assembleRelease --no-daemon --stacktrace

      - name: Release APK 올리기 (태그)
        if: startsWith(github.ref, 'refs/tags/')
        uses: actions/upload-artifact@v4
        with:
          name: steve-text-editor-release-apk
          path: app/build/outputs/apk/release/*.apk
          if-no-files-found: error
          retention-days: 90

      - name: GitHub Release 에 APK 붙이기 (태그)
        if: startsWith(github.ref, 'refs/tags/')
        uses: softprops/action-gh-release@v2
        with:
          files: app/build/outputs/apk/release/*.apk
          generate_release_notes: true
          body: |
            스티브 에디터 ${{ github.ref_name }}

            - 아래 `.apk` 파일을 폰에 내려받아 설치하면 됩니다.
            - 설치 후 텍스트 파일을 길게 눌러 **공유** 또는 **다른 앱으로 열기**에서 *스티브 에디터*를 고르세요.
```

## 방법 2 — Pickle 에게 Workflows 권한 주기

https://github.com/apps/pickle/installations/new → `stevedoremi` → Repository access 에
`steve-text-editor` 포함 → **Workflows: Read and write** 허용 → Save.
그러면 Pickle 이 태그 `v1.0.0` 을 푸시하면서 빌드·릴리스까지 알아서 끝냅니다.

## 붙인 다음

- `main` 에 커밋되면 워크플로우가 바로 한 번 돌아 debug APK artifact 가 생깁니다
  (Actions 탭 → `스티브 에디터 APK` 실행 → Artifacts → `steve-text-editor-debug-apk`).
- 릴리스 APK 와 Release 페이지는 태그가 있어야 나옵니다.
  Releases → `Draft a new release` → **Choose a tag** 에 `v1.0.0` 입력 → **Create new tag on publish**
  → 제목 `v1.0.0` → **Publish release** 를 누르면, 그 태그에 대해 워크플로우가 돌아
  `.apk` 가 그 Release 에 자동으로 붙습니다.
