from pathlib import Path

from questionary import Choice, select

from mycloud_api import create_folder, list_folders


def ensure_folder(access_token: str, name: str, parent_id: str | None, confirm_existing=False) -> str:
    """Return the existing folder ID, or create a new folder."""
    for folder in list_folders(access_token, parent_id):
        if folder["name"] != name:
            continue

        if confirm_existing:
            decision = select(
                f'Thư mục "{name}" đã tồn tại trên MyCloud.',
                choices=[
                    Choice(title="Dừng upload", value="stop"),
                    Choice(title="Đồng bộ vào thư mục hiện có", value="sync"),
                ],
                default="stop",
            ).ask()
            if decision != "sync":
                raise SystemExit(0)

        return folder["id"]

    return create_folder(access_token, name, parent_id)


def build_folder_map(
    root: Path,
    directories: list[Path],
    access_token: str,
    destination_id: str | None,
) -> dict[Path, str]:
    """Map relative local directory paths to their corresponding MyCloud IDs."""
    folder_map = {}

    for directory in directories:
        if directory == Path("."):
            folder_id = ensure_folder(
                access_token, root.name, destination_id, confirm_existing=True
            )
        else:
            parent_id = folder_map[directory.parent]
            folder_id = ensure_folder(access_token, directory.name, parent_id)

        folder_map[directory] = folder_id

    return folder_map
