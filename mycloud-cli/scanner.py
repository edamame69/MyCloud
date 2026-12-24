"""Phase 5A exercise: scan a local directory using an explicit DFS stack."""

import sys
from pathlib import Path


def scan_directory(root: Path):
    stack = [root]
    directories = []
    files = []
    while stack:
        current = stack.pop()
        directories.append(current.relative_to(root))
        for child in current.iterdir():
            if child.name.startswith(".") or child.is_symlink():
                continue
            elif child.is_file():
                files.append(child.relative_to(root))
            elif child.is_dir():
                stack.append(child)
    return directories, files

def main():
    if len(sys.argv) != 2:
        raise SystemExit(f"Cách dùng: python3 {sys.argv[0]} <đường-dẫn-thư-mục>")

    root = Path(sys.argv[1]).expanduser().absolute()
    if not root.is_dir() or root.is_symlink():
        raise SystemExit("Đường dẫn phải là một thư mục hợp lệ.")
    if not root.name or root.name.startswith("."):
        raise SystemExit("Vui lòng chọn một thư mục có tên hợp lệ và không bị ẩn.")

    directories, files = scan_directory(root)
    print(f"Thư mục gốc: {root.name}")
    print(f"Thư mục ({len(directories)}):")
    for directory in directories:
        print(f"  {directory}")
    print(f"Tệp ({len(files)}):")
    for file in files:
        print(f"  {file}")


if __name__ == "__main__":
    main()
