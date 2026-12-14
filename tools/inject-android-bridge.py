#!/usr/bin/env python3
"""downloads/android-text-editor.html -> app/src/main/assets/index.html

원본 동작은 그대로 두고 APK(WebView 껍데기) 연동만 덧붙인다.
  1) saveFile() 이 AndroidBridge.saveFile() 을 먼저 시도
  2) window.__openExternalFile(name, content)  — 공유/열기로 들어온 파일 열기
  3) window.__handleBack()                     — 뒤로가기로 모달/메뉴/찾기 바 닫기
"""
import sys
from pathlib import Path

SRC = Path("downloads/android-text-editor.html")
DST = Path("android-text-editor-app/app/src/main/assets/index.html")

html = SRC.read_text(encoding="utf-8")
orig_len = len(html)

# ---------- 1) 저장: 네이티브 저장 대화상자 ----------
old_save = """  function saveFile() {
    var name = (filenameInput.value || '').trim() || 'untitled.txt';
    if (!/\\.[A-Za-z0-9]{1,8}$/.test(name)) { name += '.txt'; }
    var blob = new Blob([editor.value], { type: 'text/plain;charset=utf-8' });"""
new_save = """  function saveFile() {
    var name = (filenameInput.value || '').trim() || 'untitled.txt';
    if (!/\\.[A-Za-z0-9]{1,8}$/.test(name)) { name += '.txt'; }
    setFilename(name);
    persistNow();
    // 안드로이드 APK 껍데기에서는 blob: 다운로드가 막히므로
    // 네이티브 저장 대화상자(ACTION_CREATE_DOCUMENT)로 저장한다.
    if (window.AndroidBridge && typeof window.AndroidBridge.saveFile === 'function') {
      try {
        window.AndroidBridge.saveFile(name, editor.value);
        return;
      } catch (err) { /* 브리지가 없으면 아래 다운로드 방식으로 넘어간다 */ }
    }
    var blob = new Blob([editor.value], { type: 'text/plain;charset=utf-8' });"""
assert html.count(old_save) == 1, "saveFile 패턴을 찾지 못했습니다"
html = html.replace(old_save, new_save)

# 원본 saveFile 끝의 중복 setFilename/persistNow 는 그대로 두어도 무해하다.

# ---------- 2) 안내 문귀(APK 에서는 다운로드 대신 저장 대화상자) ----------
html = html.replace(
    "'Ctrl+S         : 파일로 저장 (다운로드)',",
    "'Ctrl+S         : 파일로 저장 (안드로이드에서는 저장 위치를 고릅니다)',",
)

# ---------- 3) 외부 파일 열기 / 뒤로가기 훅 ----------
anchor = """  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }"""
assert html.count(anchor) == 1, "boot 호출 지점을 찾지 못했습니다"

bridge_js = """  /* ================= 안드로이드 껍데기(APK) 연동 =================
     다른 앱에서 "공유"·"다른 앱으로 열기" 로 들어온 파일을 에디터에 바로 연다.
     지금 쓰던 내용은 실행취소(Ctrl+Z)로 되돌릴 수 있게 히스토리에 남겨 둔다. */

  function openExternalFile(name, content) {
    var nm = (typeof name === 'string' && name.trim()) ? name.trim() : 'shared.txt';
    var text = (content == null) ? '' : String(content);
    if (/\\r/.test(text)) { text = text.replace(/\\r\\n/g, '\\n').replace(/\\r/g, '\\n'); }
    var hadContent = editor.value !== '' && editor.value !== WELCOME;

    pushHistory();                 // 이전 내용은 undoStack 에 남는다
    editor.value = text;
    setFilename(nm);
    editor.setSelectionRange(0, 0);
    editor.scrollTop = 0;
    prevState = state();
    lastEditAt = 0;
    redoStack.length = 0;
    closeMenus();
    if (!findBar.hidden) { closeFind(); }
    renderGutter(true);
    updateStatus();
    syncGutterScroll();
    persistNow();
    toast(hadContent ? ('열었습니다: ' + nm + ' · 이전 내용은 Ctrl+Z') : ('열었습니다: ' + nm));
    return true;
  }

  window.__openExternalFile = function (name, content) {
    try { return openExternalFile(name, content); }
    catch (err) { return false; }
  };

  // 안드로이드 뒤로가기: 열려 있는 모달·메뉴·찾기 바를 먼저 닫는다.
  // 닫을 것이 없으면 false 를 돌려주어 앱을 종료하게 한다.
  window.__handleBack = function () {
    try {
      if (!gotoDlg.hidden) { closeGoto(); return true; }
      if (openMenuEl) { closeMenus(); return true; }
      if (!findBar.hidden) { closeFind(); return true; }
      return false;
    } catch (err) { return false; }
  };

"""
html = html.replace(anchor, bridge_js + anchor)

DST.parent.mkdir(parents=True, exist_ok=True)
DST.write_text(html, encoding="utf-8")
print(f"wrote {DST} ({orig_len} -> {len(html)} bytes)")
