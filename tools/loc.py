#!/usr/bin/env python3
"""loc.py - 统计项目源码行数（总行 / 代码 / 注释 / 空行）。

零依赖，仅使用 Python 标准库，适合在 Java/Kotlin 等混合项目中快速统计。

用法:
    python3 tools/loc.py                          # 统计 src/，按语言汇总
    python3 tools/loc.py src/main/java            # 指定目录
    python3 tools/loc.py src --by-dir             # 额外按目录层级汇总
    python3 tools/loc.py src --by-dir --depth 6   # 只按更深的包汇总
    python3 tools/loc.py src --by-file            # 列出每个文件的行数
    python3 tools/loc.py src --json               # 输出 JSON，便于接入 CI
    python3 tools/loc.py src --exclude gen,build  # 追加排除目录（按名字匹配）
    python3 tools/loc.py src --include java,kt    # 只统计指定扩展名

退出码: 0 成功；2 路径不存在或无匹配文件。

说明: 注释识别是轻量状态机（行注释、块注释、字符串、Kotlin 嵌套块注释、
HTML 注释），并非完整词法分析；跨行原始字符串中的注释符可能识别不准，
用于趋势统计足够，无需与编译器行为逐字节对齐。
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import unicodedata
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

# 扩展名 -> 语言名
LANGUAGES = {
    "java": "Java",
    "kt": "Kotlin",
    "kts": "Kotlin",
    "groovy": "Groovy",
    "py": "Python",
    "js": "JavaScript",
    "jsx": "JavaScript",
    "mjs": "JavaScript",
    "ts": "TypeScript",
    "tsx": "TypeScript",
    "vue": "Vue",
    "go": "Go",
    "rs": "Rust",
    "c": "C",
    "h": "C",
    "cc": "C++",
    "cpp": "C++",
    "hpp": "C++",
    "cs": "C#",
    "rb": "Ruby",
    "php": "PHP",
    "swift": "Swift",
    "scala": "Scala",
    "sql": "SQL",
    "sh": "Shell",
    "bash": "Shell",
    "zsh": "Shell",
    "html": "HTML",
    "htm": "HTML",
    "xml": "XML",
    "css": "CSS",
    "scss": "CSS",
    "less": "CSS",
    "json": "JSON",
    "yaml": "YAML",
    "yml": "YAML",
    "toml": "TOML",
    "properties": "Properties",
    "md": "Markdown",
}

# 默认排除的目录名（任意层级）+ 以 . 开头的隐藏目录
DEFAULT_EXCLUDE_DIRS = {
    "target", "build", "out", "bin", "dist", "node_modules",
    "generated", "gen", "__pycache__", "venv", ".venv", "vendor",
}

# 各语言的行注释符（块注释统一用 /* ... */ 风格时在此列出）
LINE_COMMENT = {
    "Java": "//", "Kotlin": "//", "Groovy": "//", "Scala": "//", "Swift": "//",
    "C": "//", "C++": "//", "C#": "//", "Go": "//", "Rust": "//",
    "JavaScript": "//", "TypeScript": "//", "Vue": "//", "PHP": "//",
    "Python": "#", "Ruby": "#", "Shell": "#", "YAML": "#", "TOML": "#",
    "Properties": "#", "SQL": "--",
}

# 支持 /* ... */ 块注释的语言；Kotlin 允许嵌套
BLOCK_COMMENT = {
    "Java", "Kotlin", "Groovy", "Scala", "Swift", "C", "C++", "C#",
    "Go", "Rust", "JavaScript", "TypeScript", "Vue", "PHP", "SQL", "CSS",
}
NESTED_BLOCK = {"Kotlin", "Scala", "Swift", "Rust"}

# 支持 <!-- ... --> 注释的语言
HTML_COMMENT = {"HTML", "XML", "Markdown", "Vue"}

# 这些语言的字符串字面量不处理，避免为轻量统计引入复杂解析
NO_STRING_HANDLING = {"Python", "Shell", "Ruby", "YAML", "TOML", "Properties",
                      "SQL", "Markdown", "JSON"}


@dataclass
class Stat:
    total: int = 0
    code: int = 0
    comment: int = 0
    blank: int = 0
    files: int = 0

    def add(self, other: "Stat") -> None:
        self.total += other.total
        self.code += other.code
        self.comment += other.comment
        self.blank += other.blank
        self.files += other.files


@dataclass
class FileStat:
    path: Path
    lang: str
    rel: str
    s: Stat = field(default_factory=Stat)


def is_binary(data: bytes) -> bool:
    return b"\x00" in data[:8192]


def count_generic(text: str) -> Stat:
    """纯文本：仅区分空行/非空行。"""
    total = blank = 0
    for line in text.splitlines():
        total += 1
        if not line.strip():
            blank += 1
    return Stat(total=total, code=total - blank, blank=blank, files=1)


def count_with_comments(text: str, lang: str) -> Stat:
    """逐行统计，识别行注释、块注释与字符串（轻量状态机）。"""
    line_marker = LINE_COMMENT.get(lang)
    block = lang in BLOCK_COMMENT
    nested = lang in NESTED_BLOCK
    html = lang in HTML_COMMENT
    handle_strings = lang not in NO_STRING_HANDLING

    total = code = comment = blank = 0
    in_block = False      # /* ... */ 块注释
    in_html_block = False  # <!-- ... --> 跨行注释
    depth = 0

    for raw in text.splitlines():
        total += 1
        stripped = raw.strip()
        if not stripped:
            blank += 1
            continue

        has_code = False
        has_comment = False
        i, n = 0, len(raw)
        in_str = None  # 当前字符串引号类型
        while i < n:
            ch = raw[i]

            if in_html_block:
                has_comment = True
                end = raw.find("-->", i)
                if end == -1:
                    i = n
                else:
                    in_html_block = False
                    i = end + 3
                continue

            if in_block:
                has_comment = True
                if block and nested and raw.startswith("/*", i):
                    depth += 1
                    i += 2
                    continue
                if raw.startswith("*/", i):
                    depth -= 1
                    if depth <= 0:
                        in_block = False
                        depth = 0
                    i += 2
                    continue
                i += 1
                continue

            if in_str:
                # 处理转义与字符串结束
                if ch == "\\" and i + 1 < n:
                    i += 2
                    continue
                if ch == in_str:
                    in_str = None
                i += 1
                continue

            # 行注释
            if line_marker and raw.startswith(line_marker, i):
                has_comment = True
                break

            # 块注释开始
            if block and raw.startswith("/*", i):
                has_comment = True
                in_block = True
                depth = 1
                i += 2
                continue

            # HTML/XML 注释
            if html and raw.startswith("<!--", i):
                has_comment = True
                end = raw.find("-->", i + 4)
                if end == -1:
                    in_html_block = True
                    i = n
                else:
                    i = end + 3
                continue

            # 字符串
            if handle_strings and ch in "\"'`":
                if ch == "`" and lang in {"Java", "C", "C++", "C#", "Go"}:
                    i += 1  # 反引号不是字符串（Java 为字符字面量/模板）
                    continue
                in_str = ch
                has_code = True
                i += 1
                continue

            if not ch.isspace():
                has_code = True
            i += 1

        if has_comment and not has_code:
            comment += 1
        else:
            code += 1

    return Stat(total=total, code=code, comment=comment, blank=blank, files=1)


def count_file(path: Path, lang: str) -> Stat:
    try:
        data = path.read_bytes()
    except OSError as exc:
        print(f"warning: 无法读取 {path}: {exc}", file=sys.stderr)
        return Stat(files=0)
    if is_binary(data):
        return Stat(files=0)
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        text = data.decode("utf-8", errors="replace")

    if lang in {"JSON"}:
        return count_generic(text)
    if lang in LINE_COMMENT or lang in BLOCK_COMMENT or lang in HTML_COMMENT:
        return count_with_comments(text, lang)
    return count_generic(text)


def walk_files(root: Path, include: set[str] | None, exclude_dirs: set[str]):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(
            d for d in dirnames
            if not d.startswith(".") and d not in exclude_dirs
        )
        for name in sorted(filenames):
            if name.startswith("."):
                continue
            p = Path(dirpath) / name
            ext = p.suffix.lower().lstrip(".")
            if include is not None and ext not in include:
                continue
            if ext not in LANGUAGES:
                continue
            if not p.is_file():
                continue
            yield p, LANGUAGES[ext]


def fmt_int(n: int) -> str:
    return f"{n:,}"


def disp_width(text: str) -> int:
    """终端显示宽度：中日韩全角字符按 2 列计算。"""
    return sum(2 if unicodedata.east_asian_width(ch) in ("W", "F") else 1 for ch in text)


def print_table(rows, headers, aligns=None):
    """打印对齐的文本表格（按显示宽度对齐，兼容中文）。"""
    widths = [disp_width(h) for h in headers]
    for row in rows:
        for i, cell in enumerate(row):
            widths[i] = max(widths[i], disp_width(cell))
    aligns = aligns or ["<"] + [">"] * (len(headers) - 1)

    def line(cells):
        parts = []
        for i, cell in enumerate(cells):
            pad = widths[i] - disp_width(cell)
            parts.append((" " * pad + cell) if aligns[i] == ">" else (cell + " " * pad))
        return "  ".join(parts).rstrip()

    print(line(headers))
    print("  ".join("-" * w for w in widths))
    for row in rows:
        print(line(row))


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description="统计源码行数（总行/代码/注释/空行）",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=__doc__.split("用法:", 1)[-1] if "用法:" in __doc__ else None,
    )
    parser.add_argument("path", nargs="?", default="src", help="要统计的目录，默认 src")
    parser.add_argument("--include", help="只统计这些扩展名，逗号分隔，如 java,kt")
    parser.add_argument("--exclude", help="追加排除的目录名，逗号分隔")
    parser.add_argument("--by-file", action="store_true", help="按文件输出")
    parser.add_argument("--by-dir", action="store_true", help="按目录层级汇总")
    parser.add_argument("--depth", type=int, default=4,
                        help="--by-dir 的目录层级（相对统计根），默认 4，如 java/com/now/nowbot")
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    parser.add_argument("--top", type=int, default=20, help="--by-file 时最多显示多少行，默认 20（0 表示全部）")
    args = parser.parse_args(argv)

    root = Path(args.path)
    if not root.exists():
        print(f"error: 路径不存在: {root}", file=sys.stderr)
        return 2

    include = None
    if args.include:
        include = {e.strip().lower().lstrip(".") for e in args.include.split(",") if e.strip()}

    exclude_dirs = DEFAULT_EXCLUDE_DIRS | (
        {d.strip() for d in args.exclude.split(",") if d.strip()} if args.exclude else set()
    )

    files = list(walk_files(root, include, exclude_dirs))
    if not files:
        print(f"error: 在 {root} 下没有找到可统计的源码文件", file=sys.stderr)
        return 2

    file_stats: list[FileStat] = []
    by_lang: dict[str, Stat] = defaultdict(Stat)
    by_dir: dict[str, Stat] = defaultdict(Stat)
    total = Stat()

    for path, lang in files:
        s = count_file(path, lang)
        if s.files == 0:
            continue
        fs = FileStat(path=path, lang=lang, rel=str(path), s=s)
        file_stats.append(fs)
        by_lang[lang].add(s)
        total.add(s)

        if args.by_dir:
            rel = path.relative_to(root) if path.is_relative_to(root) else path
            parts = rel.parts[:-1]  # 去掉文件名
            key = "/".join(parts[: max(1, args.depth)]) if parts else "."
            by_dir[key].add(s)

    if args.json:
        payload = {
            "root": str(root),
            "total": total.__dict__,
            "by_language": {k: v.__dict__ for k, v in sorted(by_lang.items())},
            "by_dir": {k: v.__dict__ for k, v in sorted(by_dir.items())},
            "files": [
                {"path": fs.rel, "language": fs.lang, **fs.s.__dict__}
                for fs in sorted(file_stats, key=lambda f: f.s.code, reverse=True)
            ],
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
        return 0

    lang_rows = [
        [lang, fmt_int(s.files), fmt_int(s.code), fmt_int(s.comment), fmt_int(s.blank), fmt_int(s.total)]
        for lang, s in sorted(by_lang.items(), key=lambda kv: kv[1].code, reverse=True)
    ]
    lang_rows.append(["合计", fmt_int(total.files), fmt_int(total.code),
                      fmt_int(total.comment), fmt_int(total.blank), fmt_int(total.total)])

    print(f"统计目录: {root.resolve()}")
    print()
    print("按语言:")
    print_table(lang_rows, ["语言", "文件", "代码", "注释", "空行", "总行"])

    if args.by_dir:
        dir_rows = [
            [k, fmt_int(s.files), fmt_int(s.code), fmt_int(s.comment), fmt_int(s.blank), fmt_int(s.total)]
            for k, s in sorted(by_dir.items(), key=lambda kv: kv[1].code, reverse=True)
        ]
        print()
        print("按目录:")
        print_table(dir_rows, ["目录", "文件", "代码", "注释", "空行", "总行"])

    if args.by_file:
        shown = file_stats
        if args.top and args.top > 0:
            shown = sorted(file_stats, key=lambda f: f.s.code, reverse=True)[: args.top]
        print()
        print(f"按文件（按代码行排序，显示 {len(shown)}/{len(file_stats)} 个）:")
        file_rows = [
            [fmt_int(fs.s.code), fmt_int(fs.s.comment), fmt_int(fs.s.blank), fmt_int(fs.s.total), fs.rel]
            for fs in shown
        ]
        print_table(file_rows, ["代码", "注释", "空行", "总行", "文件"], aligns=[">", ">", ">", ">", "<"])

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
