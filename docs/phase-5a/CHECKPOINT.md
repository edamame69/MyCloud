# Checkpoint thực hành — trước incremental sync

Nhánh local `learning/phase-5a-before-incremental` tại `8910801` lưu cả hai file bạn đã sửa trước bài tập. Muốn luyện riêng, từ gốc repo chạy:

```bash
git worktree add --detach ../MyCloud-practice-5A learning/phase-5a-before-incremental
cd ../MyCloud-practice-5A/mycloud-cli
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
```


## Bài tập tiếp theo

Bạn đã nối DFS, ánh xạ UUID và upload tuần tự. Bạn đã tự chọn dict ngoài dùng UUID thư mục, dict trong dùng tên tệp và SHA-256 hoặc `None`. Bắt đầu ở `transfer_directory()` trong `transfer.py`.

1. Dùng `list_files()` đúng một lần cho từng thư mục có tệp, kể cả khi server trả về danh sách rỗng.
2. Phân biệt tên mới và tên đã có nhưng thiếu SHA bằng `in`. Bỏ qua tệp cũ thiếu SHA và in rõ lý do.
3. Khi cả hai bản cùng thay đổi so với lần đồng bộ trước và khác nhau, bỏ qua tệp, tiếp tục xử lý và liệt kê đường dẫn xung đột ở cuối.
4. Nếu chưa có mốc và hai bản khác nội dung, hãy báo xung đột. Chỉ ghi mốc SQLite khi hai bản đã được xác nhận trùng nhau.
5. Thử với hai đường dẫn `src/main.py` và `test/main.py`, một thư mục trống và một tệp thay nội dung nhưng giữ nguyên số byte. Dùng mock trước khi gọi dịch vụ thật.

Bản học dùng API cũ. Hãy so sánh các lựa chọn của mình với bản hoàn chỉnh sau khi tự viết xong. Giữ thông tin đăng nhập bên ngoài Git.
