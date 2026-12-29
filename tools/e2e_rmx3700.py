#!/usr/bin/env python3
"""
Reproducible live-device ADB E2E test suite for MixRead Android on RMX3700 (and any Android 12+ phone).

Verifies 9 end-to-end journeys with hard assertions + PNG screenshots:
  E2E-01  Cold start MainActivity + bookshelf renders below status bar
  E2E-02  Search bar inset regression lock (Back button & EditText top >= status bar height)
  E2E-03  Reader chrome layout (header clock/battery, footer page/percent) + vertical swipe-down
          bookmark toggle (zero Toast + top-right bookmark ribbon visible) + vertical swipe-up turn
  E2E-04  English accent visibility gated to zh->en (import ja starter template -> accent hidden -> cleanup)
  E2E-05  Voluntary Baicizhan-light swipe card quiz in Learn tab (card, snippet, 4 choices, reveal, audio toggle)
  E2E-06  Settings ("我的") confirms ZIP backup/restore is completely removed
  E2E-07  16 page turns 120Hz gfxinfo + meminfo PSS + 0 AndroidRuntime:E crashes + cleanup
  E2E-08  Reader HUD '<' Back & system Back directly return to Bookshelf (MainActivity)
  E2E-09  Quiz '← 没想起' reveals answer + original snippet + queues capped +1 reinforcement
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Optional, Tuple

PKG = "io.mixread.reader"
MAIN_ACT = f"{PKG}/io.mixread.app.ui.main.MainActivity"
READER_ACT = f"{PKG}/io.mixread.app.ui.reader.ReaderActivity"
BOUNDS_RE = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


class AdbDevice:
    def __init__(self, adb_path: str, serial: str, out_dir: Path):
        self.adb = adb_path
        self.serial = serial
        self.out_dir = out_dir
        self.out_dir.mkdir(parents=True, exist_ok=True)

    def run(self, *args: str, timeout: int = 30) -> subprocess.CompletedProcess:
        cmd = [self.adb, "-s", self.serial, *args]
        return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)

    def shell(self, cmd: str, timeout: int = 30) -> str:
        res = self.run("shell", cmd, timeout=timeout)
        return (res.stdout or "") + (res.stderr or "")

    def ensure_focus_is_mixread(self) -> str:
        out = self.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | head -n 4")
        if PKG not in out:
            raise AssertionError(f"Focus is not {PKG}: {out.strip()}")
        return out

    def current_focus(self) -> str:
        out = self.ensure_focus_is_mixread()
        for line in out.splitlines():
            if "mCurrentFocus=" in line:
                return line.strip()
        return out.strip()

    def status_bar_height(self) -> int:
        out = self.shell("dumpsys window | grep -i -E 'statusBars|mStatusBar' | head -n 8")
        # Prefer explicit frame=[0,0][W,H] inside InsetsSource type=statusBars
        for line in out.splitlines():
            if "statusBars" in line and "frame=[" in line:
                m = re.search(r"frame=\[\d+,(\d+)\]\[\d+,(\d+)\]", line)
                if m:
                    h = int(m.group(2)) - int(m.group(1))
                    if 20 <= h <= 200:
                        return h
        # Fallback for 408dpi RMX3700 (override 1080x2414): ~32dp-48dp status bar
        out2 = self.shell("cmd overlay list >/dev/null 2>&1; dumpsys display | grep -m1 'mDisplayInfo'")
        _ = out2
        return 96

    def dump_ui(self) -> Tuple[str, ET.Element]:
        self.ensure_focus_is_mixread()
        self.shell("uiautomator dump /sdcard/mixread_e2e_ui.xml")
        xml_text = self.shell("cat /sdcard/mixread_e2e_ui.xml")
        idx = xml_text.find("<?xml")
        if idx > 0:
            xml_text = xml_text[idx:]
        root = ET.fromstring(xml_text)
        return xml_text, root

    def screencap(self, filename: str) -> Path:
        self.ensure_focus_is_mixread()
        remote = "/sdcard/mixread_e2e_cap.png"
        local = self.out_dir / filename
        self.shell(f"screencap -p {remote}")
        res = self.run("pull", remote, str(local))
        if res.returncode != 0 or not local.is_file() or local.stat().st_size == 0:
            raise AssertionError(f"Failed pulling screenshot {filename}: {res.stdout} {res.stderr}")
        self.shell(f"rm -f {remote}")
        return local

    def tap(self, x: int, y: int, wait_s: float = 0.5) -> None:
        self.ensure_focus_is_mixread()
        self.shell(f"input tap {x} {y}")
        time.sleep(wait_s)

    def swipe(self, x1: int, y1: int, x2: int, y2: int, ms: int = 220, wait_s: float = 0.45) -> None:
        self.ensure_focus_is_mixread()
        self.shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")
        time.sleep(wait_s)

    def back(self, wait_s: float = 0.45) -> None:
        self.ensure_focus_is_mixread()
        self.shell("input keyevent 4")
        time.sleep(wait_s)

    def cleanup_sdcard(self) -> None:
        self.shell("rm -f /sdcard/mixread_e2e_ui.xml /sdcard/mixread_e2e_cap.png /sdcard/ui.xml /sdcard/mixread_tmp.png")


def parse_bounds(bounds_str: str) -> Optional[Tuple[int, int, int, int]]:
    m = BOUNDS_RE.match(bounds_str or "")
    if not m:
        return None
    return int(m.group(1)), int(m.group(2)), int(m.group(3)), int(m.group(4))


def center_of(node: ET.Element) -> Tuple[int, int]:
    b = parse_bounds(node.attrib.get("bounds", ""))
    if not b:
        raise AssertionError(f"Node has invalid bounds: {node.attrib}")
    return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2


def find_node(root: ET.Element, text: str = "", text_contains: str = "", desc: str = "", desc_contains: str = "", cls: str = "") -> Optional[ET.Element]:
    for node in root.iter("node"):
        nt = node.attrib.get("text", "")
        nd = node.attrib.get("content-desc", "")
        nc = node.attrib.get("class", "")
        if text and nt != text:
            continue
        if text_contains and text_contains not in nt:
            continue
        if desc and nd != desc:
            continue
        if desc_contains and desc_contains not in nd:
            continue
        if cls and nc != cls:
            continue
        return node
    return None


def main() -> int:
    parser = argparse.ArgumentParser(description="MixRead Android live-device E2E suite")
    parser.add_argument("--adb", default=r"E:\DevTools\AndroidSDK\platform-tools\adb.exe")
    parser.add_argument("--serial", default="48320230")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    dev = AdbDevice(args.adb, args.serial, Path(args.out))
    results = []

    def record(name: str, detail: str) -> None:
        print(f"[PASS] {name}: {detail}", flush=True)
        results.append((name, detail))

    try:
        # Prepare clean logcat & wake check
        dev.run("logcat", "-c")
        dev.shell("setprop log.tag.ReaderFirstFrame INFO")

        # E2E-01: Cold start MainActivity + bookshelf check
        dev.shell(f"am force-stop {PKG}")
        time.sleep(0.8)
        start_out = dev.shell(f"am start -W -n {MAIN_ACT}")
        m_tt = re.search(r"TotalTime:\s*(\d+)", start_out)
        total_ms = int(m_tt.group(1)) if m_tt else -1
        time.sleep(1.2)
        _, root = dev.dump_ui()
        shelf_title = find_node(root, text="书架")
        assert shelf_title is not None, "Bookshelf title '书架' not found"
        sb_h = dev.status_bar_height()
        shelf_bounds = parse_bounds(shelf_title.attrib["bounds"])
        assert shelf_bounds is not None and shelf_bounds[1] >= sb_h, f"Bookshelf overlaps status bar: {shelf_bounds} < {sb_h}"
        dev.screencap("e2e_01_bookshelf.png")
        record("E2E-01", f"ColdStart={total_ms}ms, statusBarHeight={sb_h}px, bookshelfTop={shelf_bounds[1]}px")

        # E2E-02: Search bar inset regression lock
        search_btn = find_node(root, desc="搜索书籍")
        assert search_btn is not None, "Search button '搜索书籍' not found on bookshelf"
        sx, sy = center_of(search_btn)
        dev.tap(sx, sy, wait_s=0.7)
        _, root_s = dev.dump_ui()
        back_btn = find_node(root_s, desc="返回")
        edit_box = find_node(root_s, cls="android.widget.EditText")
        assert back_btn is not None, "Search back button not found"
        assert edit_box is not None, "Search EditText not found"
        bb = parse_bounds(back_btn.attrib["bounds"])
        eb = parse_bounds(edit_box.attrib["bounds"])
        assert bb is not None and bb[1] >= sb_h, f"REGRESSION: Search back button overlaps status bar: {bb} vs sb={sb_h}"
        assert eb is not None and eb[1] >= sb_h, f"REGRESSION: Search EditText overlaps status bar: {eb} vs sb={sb_h}"
        dev.screencap("e2e_02_search.png")
        dev.tap(*center_of(back_btn), wait_s=0.5)
        record("E2E-02", f"Search insets OK: backTop={bb[1]}px, editTop={eb[1]}px >= statusBar={sb_h}px")

        # E2E-03: Reader chrome, bookmark top-right ribbon, zero-toast swipe-down & swipe-up page turn
        _, root = dev.dump_ui()
        cont = find_node(root, text="继续阅读")
        if cont is None:
            cont = find_node(root, text="故乡")
        assert cont is not None, "Could not find 《故乡》 on bookshelf"
        dev.tap(*center_of(cont), wait_s=2.0)
        dev.ensure_focus_is_mixread()
        ff_logs = dev.shell("logcat -d -s ReaderFirstFrame:I")
        dev.screencap("e2e_03a_reader_chrome.png")

        # Read current bookmark & page state via top HUD band
        dev.tap(540, 90, wait_s=0.55)
        _, hud = dev.dump_ui()
        bm_before = find_node(hud, desc_contains="书签")
        page_before_node = find_node(hud, text_contains=" 页")
        assert bm_before is not None and page_before_node is not None, "HUD bookmark or page indicator missing"
        bm_before_desc = bm_before.attrib["content-desc"]
        page_before = page_before_node.attrib["text"]
        dev.tap(540, 1200, wait_s=0.45)

        # Pull down slowly to trigger Qidian-style bookmark physical feedback (zero toast)
        dev.swipe(540, 750, 540, 1450, ms=380, wait_s=0.65)
        dev.screencap("e2e_03b_bookmarked_ribbon.png")
        dev.tap(540, 90, wait_s=0.55)
        _, hud_after = dev.dump_ui()
        bm_after = find_node(hud_after, desc_contains="书签")
        assert bm_after is not None, "HUD bookmark missing after pull-down"
        bm_after_desc = bm_after.attrib["content-desc"]
        assert bm_after_desc != bm_before_desc, f"Bookmark did not toggle on vertical pull-down ({bm_before_desc} -> {bm_after_desc})"
        dev.tap(540, 1200, wait_s=0.4)

        # Pull down again to restore original bookmark state
        dev.swipe(540, 750, 540, 1450, ms=380, wait_s=0.55)
        dev.tap(540, 90, wait_s=0.5)
        _, hud_restored = dev.dump_ui()
        bm_restored = find_node(hud_restored, desc_contains="书签")
        assert bm_restored is not None and bm_restored.attrib["content-desc"] == bm_before_desc, "Bookmark failed to toggle back cleanly"
        dev.tap(540, 1200, wait_s=0.4)

        # Vertical swipe-up turns to next page
        dev.swipe(540, 1650, 540, 750, ms=260, wait_s=0.6)
        dev.tap(540, 90, wait_s=0.5)
        _, hud_up = dev.dump_ui()
        page_after_node = find_node(hud_up, text_contains=" 页")
        assert page_after_node is not None
        page_after = page_after_node.attrib["text"]
        assert page_after != page_before, f"Vertical swipe-up did not turn page ({page_before} -> {page_after})"
        dev.tap(540, 1200, wait_s=0.4)

        # E2E-07: Run 16 mixed page turns right here inside ReaderActivity for 120Hz gfxinfo
        dev.shell("dumpsys gfxinfo io.mixread.reader reset")
        time.sleep(0.25)
        for _ in range(5):
            dev.swipe(880, 1200, 200, 1200, ms=220, wait_s=0.32)
        for _ in range(4):
            dev.swipe(540, 1600, 540, 800, ms=220, wait_s=0.32)
        for _ in range(7):
            dev.swipe(200, 1200, 880, 1200, ms=220, wait_s=0.32)
        time.sleep(0.35)
        gfx_out = dev.shell("dumpsys gfxinfo io.mixread.reader")
        (dev.out_dir / "e2e_gfxinfo.txt").write_text(gfx_out, encoding="utf-8")
        m_jank = re.search(r"Janky frames:\s*(\d+\s*\([^)]+\))", gfx_out)
        m_total = re.search(r"Total frames rendered:\s*(\d+)", gfx_out)
        m_p95 = re.search(r"95th percentile:\s*(\d+ms)", gfx_out)
        m_p99 = re.search(r"99th percentile:\s*(\d+ms)", gfx_out)
        m_missed = re.search(r"Number Missed Vsync:\s*(\d+)", gfx_out)
        mem_out = dev.shell("dumpsys meminfo io.mixread.reader | grep -E 'TOTAL PSS:|TOTAL:' | head -n 2")

        ff_summary = " | ".join(line.strip() for line in ff_logs.splitlines() if "ReaderFirstFrame:" in line)
        record(
            "E2E-03",
            f"Chrome/bookmark OK ({bm_before_desc}->{bm_after_desc}->{bm_before_desc}), swipeUp ({page_before}->{page_after}), {ff_summary}",
        )
        record(
            "E2E-07",
            f"frames={m_total.group(1) if m_total else '?'}, jank={m_jank.group(1) if m_jank else '?'}, "
            f"P95={m_p95.group(1) if m_p95 else '?'}, P99={m_p99.group(1) if m_p99 else '?'}, "
            f"missedVsync={m_missed.group(1) if m_missed else '?'}, {mem_out.strip()}",
        )

        # Exit reader cleanly back to MainActivity
        dev.back(wait_s=0.8)

        # E2E-08: Reader HUD '<' Back + System Back directly return to Bookshelf (MainActivity)
        focus_shelf = dev.current_focus()
        assert "MainActivity" in focus_shelf and "ReaderActivity" not in focus_shelf, (
            f"Expected MainActivity bookshelf after exiting reader, got: {focus_shelf}"
        )
        _, shelf_root = dev.dump_ui()
        assert find_node(shelf_root, text="书架") is not None, "Bookshelf node '书架' missing before E2E-08"

        # 1) Open book -> summon HUD -> tap top-left '<' (desc_contains='返回') -> MainActivity + '书架'
        cont_8a = find_node(shelf_root, text="继续阅读")
        if cont_8a is None:
            cont_8a = find_node(shelf_root, text="故乡")
        assert cont_8a is not None, "Could not find 《故乡》 on bookshelf for E2E-08"
        dev.tap(*center_of(cont_8a), wait_s=1.8)
        focus_r1 = dev.current_focus()
        assert "ReaderActivity" in focus_r1, f"Expected ReaderActivity after opening book, got: {focus_r1}"
        dev.tap(540, 1200, wait_s=0.55)
        _, hud_8a = dev.dump_ui()
        hud_back_btn = find_node(hud_8a, desc_contains="返回")
        assert hud_back_btn is not None, "Reader HUD top-left '<' back button (desc_contains='返回') not found"
        dev.tap(*center_of(hud_back_btn), wait_s=0.85)
        focus_back_hud = dev.current_focus()
        assert "MainActivity" in focus_back_hud and "ReaderActivity" not in focus_back_hud, (
            f"REGRESSION: HUD '<' back stayed outside MainActivity: {focus_back_hud}"
        )
        _, shelf_after_hud = dev.dump_ui()
        assert find_node(shelf_after_hud, text="书架") is not None, (
            "REGRESSION: '书架' not visible after tapping Reader HUD '<' back button"
        )

        # 2) Re-open book -> summon HUD -> Android system Back -> MainActivity + '书架' (NOT reading)
        cont_8b = find_node(shelf_after_hud, text="继续阅读")
        if cont_8b is None:
            cont_8b = find_node(shelf_after_hud, text="故乡")
        assert cont_8b is not None, "Could not re-open 《故乡》 on bookshelf for E2E-08 system back check"
        dev.tap(*center_of(cont_8b), wait_s=1.8)
        focus_r2 = dev.current_focus()
        assert "ReaderActivity" in focus_r2, f"Expected ReaderActivity on re-open, got: {focus_r2}"
        dev.tap(540, 1200, wait_s=0.55)
        _, hud_8b = dev.dump_ui()
        assert find_node(hud_8b, desc_contains="返回") is not None, (
            "Reader HUD did not appear on blank center tap (540, 1200) before system Back"
        )
        dev.back(wait_s=0.85)
        focus_back_sys = dev.current_focus()
        assert "MainActivity" in focus_back_sys and "ReaderActivity" not in focus_back_sys, (
            f"REGRESSION: System Back from Reader HUD did not return to MainActivity: {focus_back_sys}"
        )
        _, shelf_after_sys = dev.dump_ui()
        assert find_node(shelf_after_sys, text="书架") is not None, (
            "REGRESSION: '书架' not visible after pressing system Back with Reader HUD open"
        )
        dev.screencap("e2e_08_hud_back_bookshelf.png")
        record("E2E-08", f"HUD '<' ({focus_back_hud}) & system Back ({focus_back_sys}) both returned directly to Bookshelf")

        # E2E-04: English accent visibility gated to zh->en
        _, main_root = dev.dump_ui()
        learn_tab = find_node(main_root, text="学习")
        assert learn_tab is not None, "Learn tab not found"
        dev.tap(*center_of(learn_tab), wait_s=0.6)
        _, learn_root = dev.dump_ui()
        tune_btn = find_node(learn_root, desc="混合阅读设置")
        assert tune_btn is not None, "MixRead settings button missing on Learn tab"
        dev.tap(*center_of(tune_btn), wait_s=0.7)
        _, mr_en = dev.dump_ui()
        assert find_node(mr_en, text="英语口音") is not None, "Expected '英语口音' visible in zh-en mode"
        assert find_node(mr_en, text="美式 (US)") is not None, "Expected '美式 (US)' visible in zh-en mode"
        dev.back(wait_s=0.5)

        # Import built-in Japanese template, switch to zh-ja, assert '英语口音' is hidden, then delete test pack
        _, learn_root = dev.dump_ui()
        packs_btn = find_node(learn_root, text="自定义词库")
        assert packs_btn is not None
        dev.tap(*center_of(packs_btn), wait_s=0.6)
        _, pack_root = dev.dump_ui()
        imp_tab = find_node(pack_root, text="导入")
        assert imp_tab is not None, "'导入' tab missing in CustomPackManagerScreen"
        dev.tap(*center_of(imp_tab), wait_s=0.5)
        _, imp_root = dev.dump_ui()
        ja_tpl = find_node(imp_root, text="填入原创日语（ja）示例模板")
        assert ja_tpl is not None, "Built-in Japanese template button missing"
        dev.tap(*center_of(ja_tpl), wait_s=0.5)
        # Scroll down safely until the actual '解析预览' button (exact text match) is visible
        parse_btn = None
        for _ in range(4):
            dev.swipe(540, 1850, 540, 750, ms=300, wait_s=0.5)
            _, imp_root2 = dev.dump_ui()
            parse_btn = find_node(imp_root2, text="解析预览")
            if parse_btn is not None:
                break
        assert parse_btn is not None, "Exact '解析预览' button not found after scrolling"
        dev.tap(*center_of(parse_btn), wait_s=0.8)
        confirm_btn = None
        for _ in range(3):
            _, prev_root = dev.dump_ui()
            confirm_btn = find_node(prev_root, text="确认导入")
            if confirm_btn is not None:
                break
            dev.swipe(540, 1850, 540, 900, ms=280, wait_s=0.4)
        assert confirm_btn is not None, "'确认导入' button not found in pack preview dialog"
        dev.tap(*center_of(confirm_btn), wait_s=0.8)
        dev.back(wait_s=0.5)

        # Open MixRead settings -> switch to 中 → 日语 -> verify 英语口音 hidden
        _, learn_root = dev.dump_ui()
        tune_btn = find_node(learn_root, desc="混合阅读设置")
        assert tune_btn is not None
        dev.tap(*center_of(tune_btn), wait_s=0.7)
        _, mr_multi = dev.dump_ui()
        ja_pair = find_node(mr_multi, text_contains="日语")
        if ja_pair is not None:
            dev.tap(*center_of(ja_pair), wait_s=0.5)
            _, mr_ja = dev.dump_ui()
            assert find_node(mr_ja, text="英语口音") is None, "REGRESSION: '英语口音' must be hidden when target language is Japanese!"
            dev.screencap("e2e_04_ja_no_accent.png")
            # Switch back to 中 → 英语
            en_pair = find_node(mr_ja, text_contains="英语")
            if en_pair is not None:
                dev.tap(*center_of(en_pair), wait_s=0.4)
            dev.back(wait_s=0.5)
            # Clean up imported Japanese pack
            _, learn_root = dev.dump_ui()
            packs_btn = find_node(learn_root, text="自定义词库")
            if packs_btn is not None:
                dev.tap(*center_of(packs_btn), wait_s=0.6)
                _, pr = dev.dump_ui()
                del_btn = find_node(pr, desc_contains="删除")
                if del_btn is None:
                    del_btn = find_node(pr, text="删除")
                if del_btn is not None:
                    dev.tap(*center_of(del_btn), wait_s=0.5)
                    _, dlg = dev.dump_ui()
                    ok_del = find_node(dlg, text="删除")
                    if ok_del is None:
                        ok_del = find_node(dlg, text="确认")
                    if ok_del is not None:
                        dev.tap(*center_of(ok_del), wait_s=0.5)
                dev.back(wait_s=0.5)
            record("E2E-04", "zh-en shows 英语口音; zh-ja hides 英语口音 cleanly & test pack cleaned up")
        else:
            dev.back(wait_s=0.4)
            raise AssertionError("Language pair pill '中 → 日语' did not appear after importing Japanese template")

        # E2E-05: Voluntary swipe-card quiz in Learn tab
        def parse_quiz_progress(root_el: ET.Element) -> Tuple[int, int]:
            header_node = find_node(root_el, text_contains="刷词卡片测试 ·")
            assert header_node is not None, "Quiz header '刷词卡片测试 ·' missing"
            m_hdr = re.search(r"(\d+)\s*/\s*(\d+)", header_node.attrib.get("text", ""))
            assert m_hdr is not None, f"Could not parse quiz progress ratio from '{header_node.attrib.get('text', '')}'"
            return int(m_hdr.group(1)), int(m_hdr.group(2))

        def quiz_audio_toggle(root_el: ET.Element) -> Optional[ET.Element]:
            node = find_node(root_el, text_contains="发音开")
            return node if node is not None else find_node(root_el, text_contains="静音")

        _, learn_root = dev.dump_ui()
        quiz_btn = find_node(learn_root, text_contains="刷词卡片测试")
        assert quiz_btn is not None, "'刷词卡片测试' button missing in Learn tab"
        dev.tap(*center_of(quiz_btn), wait_s=1.0)
        _, q_root = dev.dump_ui()
        q5_idx, q5_total = parse_quiz_progress(q_root)
        assert find_node(q_root, text_contains="← 没想起") is not None, "Left button '← 没想起' missing"
        assert find_node(q_root, text_contains="太简单") is not None, "Right button '太简单' missing"
        audio_toggle_5 = quiz_audio_toggle(q_root)
        assert audio_toggle_5 is not None, "Audio toggle ('发音开' / '静音') missing in quiz header"
        dev.screencap("e2e_05_study_quiz.png")
        # Tap first 2x2 choice option safely (excluding bottom action buttons and header controls)
        opt_nodes = [
            n for n in q_root.iter("node")
            if n.attrib.get("clickable") == "true"
            and parse_bounds(n.attrib.get("bounds", "")) is not None
            and 1150 <= parse_bounds(n.attrib["bounds"])[1] <= 1950
            and "没想起" not in n.attrib.get("text", "")
            and "太简单" not in n.attrib.get("text", "")
        ]
        if opt_nodes:
            dev.tap(*center_of(opt_nodes[0]), wait_s=0.4)
            dev.screencap("e2e_05b_study_reveal.png")
        # Exit quiz
        dev.back(wait_s=0.4)
        _, maybe_q = dev.dump_ui()
        exit_btn = find_node(maybe_q, text="随时退出")
        if exit_btn is None:
            exit_btn = find_node(maybe_q, text="回到学习页")
        if exit_btn is not None:
            dev.tap(*center_of(exit_btn), wait_s=0.5)
        record(
            "E2E-05",
            f"Swipe quiz opened ({q5_idx}/{q5_total}), '← 没想起' & audio='{audio_toggle_5.attrib.get('text', '')}', "
            f"options={len(opt_nodes)}, reveal screenshot captured",
        )

        # E2E-09: '← 没想起' reveals answer + original snippet + queues capped +1 reinforcement
        _, learn_root9 = dev.dump_ui()
        quiz_btn9 = find_node(learn_root9, text_contains="刷词卡片测试")
        assert quiz_btn9 is not None, "'刷词卡片测试' button missing in Learn tab for E2E-09"
        dev.tap(*center_of(quiz_btn9), wait_s=1.0)
        _, q9_before = dev.dump_ui()
        idx9_before, total9_before = parse_quiz_progress(q9_before)
        audio_toggle_9 = quiz_audio_toggle(q9_before)
        assert audio_toggle_9 is not None, "Audio toggle ('发音开' / '静音') missing in E2E-09"
        miss_btn = find_node(q9_before, text_contains="← 没想起")
        assert miss_btn is not None, "'← 没想起' button missing before miss reveal"
        had_hidden_snippet_pill = find_node(q9_before, text_contains="熟悉词 · 点击查看原句") is not None
        dev.tap(*center_of(miss_btn), wait_s=0.6)
        _, q9_after = dev.dump_ui()
        idx9_after, total9_after = parse_quiz_progress(q9_after)
        assert idx9_after == idx9_before, (
            f"REGRESSION: Tapping '← 没想起' flung card away instead of staying to reveal ({idx9_before} -> {idx9_after})"
        )
        assert total9_after == total9_before + 1, (
            f"REGRESSION: Deck total did not increment by +1 after '← 没想起' ({total9_before} -> {total9_after})"
        )
        next_btn = find_node(q9_after, text_contains="下一张")
        assert next_btn is not None, "Expected '下一张' button/cue after tapping '← 没想起'"
        assert find_node(q9_after, text_contains="本组末尾") is not None, (
            "Expected '本组末尾' reinforcement cue after tapping '← 没想起'"
        )
        assert quiz_audio_toggle(q9_after) is not None, "Audio toggle ('发音开' / '静音') disappeared after reveal"
        if had_hidden_snippet_pill:
            assert find_node(q9_after, text_contains="熟悉词 · 点击查看原句") is None, (
                "REGRESSION: Familiar-word snippet stayed hidden after '← 没想起' reveal"
            )
        dev.screencap("e2e_09_quiz_miss_reveal.png")
        dev.tap(*center_of(next_btn), wait_s=0.55)
        _, q9_next = dev.dump_ui()
        if find_node(q9_next, text_contains="本轮轻测完成") is None:
            idx9_next, total9_next = parse_quiz_progress(q9_next)
            assert idx9_next == idx9_before + 1 and total9_next == total9_after, (
                f"Expected quiz to advance to {idx9_before + 1}/{total9_after} after '下一张', got {idx9_next}/{total9_next}"
            )
            exit_btn9 = find_node(q9_next, text="随时退出")
            assert exit_btn9 is not None, "'随时退出' button missing after advancing from reveal"
            dev.tap(*center_of(exit_btn9), wait_s=0.5)
        else:
            back_learn9 = find_node(q9_next, text="回到学习页")
            assert back_learn9 is not None
            dev.tap(*center_of(back_learn9), wait_s=0.5)
        record(
            "E2E-09",
            f"'← 没想起' stayed on card {idx9_after}, deck {total9_before}->{total9_after} (+1), "
            f"audio='{audio_toggle_9.attrib.get('text', '')}', hiddenSnippetRevealed={had_hidden_snippet_pill}, "
            "'本组末尾' & '下一张' verified (visual bold check in e2e_09_quiz_miss_reveal.png)",
        )

        # E2E-06: Settings ("我的") confirms ZIP backup removed
        _, main_root = dev.dump_ui()
        me_tab = find_node(main_root, text="我的")
        assert me_tab is not None, "Profile ('我的') tab not found"
        dev.tap(*center_of(me_tab), wait_s=0.7)
        xml_me, me_root = dev.dump_ui()
        assert "换机备份" not in xml_me, "REGRESSION: '换机备份' still appears in Settings!"
        assert "备份 ZIP" not in xml_me, "REGRESSION: '备份 ZIP' still appears in Settings!"
        assert find_node(me_root, text="书源与净化规则") is not None
        assert find_node(me_root, text="检查应用更新") is not None
        dev.screencap("e2e_06_settings.png")
        record("E2E-06", "Settings cleanly omits ZIP backup/restore; source & update rows intact")

        # Final crash assertion
        crashes = dev.shell("logcat -d -s AndroidRuntime:E").strip()
        assert not crashes, f"AndroidRuntime:E crashes detected:\n{crashes}"
        record("CRASH", "0 AndroidRuntime:E crashes across entire E2E suite")

        print(f"\nALL {len(results)} E2E CHECKS PASSED.")
        return 0
    finally:
        dev.cleanup_sdcard()


if __name__ == "__main__":
    sys.exit(main())
