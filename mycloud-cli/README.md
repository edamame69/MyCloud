# MyCloud CLI · Phase 5A

Đồng bộ một chiều từ máy lên MyCloud. Chạy thủ công với Python 3.11+ và Spring Boot của cùng phiên bản tại `http://127.0.0.1:8080/api`. Dữ liệu tệp đi thẳng tới URL do backend cấp. Để cập nhật an toàn, kho lưu trữ cần trả về mã phiên bản và SHA-256 cho mỗi đối tượng.

## Chạy thử

Từ thư mục `mycloud-cli` trên macOS hoặc Linux, chạy các lệnh sau với đường dẫn của bạn.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python upload.py /path/to/Project --workers 4
.venv/bin/python upload.py /path/to/Project/notes.txt
```

Nhập email và mật khẩu khi CLI hỏi. Chọn thư mục bằng ↑/↓ và Enter. Chọn **Tải vào đây** để dùng thư mục hiện tại. Nếu chọn Backup khi tải Project, kết quả là Backup/Project. Khi chạy lại, chọn đồng bộ vào thư mục đã có để tiếp tục. Mặc định là dừng khi gặp thư mục gốc trùng tên. Dùng `--workers 1` để tải tuần tự hoặc chọn từ 1 đến 32. Mặc định là 4.

CLI dùng DFS, giữ thư mục rỗng, bỏ qua tên bắt đầu bằng dấu chấm và liên kết tượng trưng. Xóa tệp trên máy sẽ giữ bản MyCloud. CLI chỉ gửi dữ liệu theo chiều lên. Tệp chỉ đổi trên MyCloud được giữ ở đó. Người dùng có thể chủ động tải bản mong muốn về từ dashboard.

## Cách quyết định cho mỗi tệp

1. `scanner.py` quét cây. `sync.py` ánh xạ đường dẫn sang UUID, rồi lập dict theo thư mục đích và tên tệp. Mỗi thư mục đích có tệp local cần so sánh được đọc danh sách tệp một lần.
2. `transfer.py` tính SHA-256 theo luồng. So sánh ba giá trị gồm nội dung local, nội dung MyCloud và mốc đã xác nhận trong `~/.mycloud/history.sqlite3`. Mốc phân biệt server, tài khoản, đường dẫn tuyệt đối và UUID thư mục đích. Mỗi mốc gồm UUID tệp và SHA-256. SQLite còn lưu UUID của bản cài CLI để nhận diện lượt tải dở.
3. Nếu hai bản giống nhau, CLI ghi nhận mốc khi cần và bỏ qua PUT. Tệp mới được tải lên. Chỉ local đổi thì CLI gửi UUID và SHA-256 trước đó, backend kiểm tra lại để tránh ghi đè khi có thay đổi sau lúc quét. Tệp READY cũ thiếu SHA-256 được bỏ qua và in cảnh báo.
4. Khi cả hai cùng sửa khác nhau hoặc chưa có mốc mà nội dung khác nhau, CLI bỏ qua và liệt kê xung đột ở cuối. Các tệp độc lập vẫn được xử lý. Muốn giải quyết, giữ một bản sao riêng rồi đưa bản local về đúng nội dung MyCloud, chạy lại để tạo mốc trước khi sửa tiếp.
5. Spring Boot chuẩn bị phiên qua `POST /api/files/sync-request`. Sau PUT, CLI gọi `POST /api/files/{fileId}/sync-complete/{attemptId}`. Backend xác minh dung lượng, SHA-256 và mã phiên bản trước khi chuyển sang bản mới. Trong lúc chờ, URL tải xuống vẫn trỏ đến phiên bản đã xác nhận trước đó.

## Chạy lại sau lỗi

- CLI thử tối đa 3 lượt cho một tệp với lỗi tạm thời. Nếu chỉ mất phản hồi bước hoàn tất, CLI gửi lại bước xác nhận. Tệp đã bị thay đổi ở cả hai nơi được báo xung đột.
- Khi phiên hết hạn, đăng nhập và chạy lại lệnh. CLI quét từ đầu, bỏ qua các tệp đã hoàn tất có nội dung khớp. Với lượt dở, cùng bản cài SQLite được phép gửi lại toàn bộ nội dung mới từ byte 0 nếu bản cloud vẫn khớp mốc. Mỗi tệp dùng một PUT, phù hợp với tệp nhỏ và vừa.
- Giữ lại tệp SQLite trên máy. Mất hoặc sao chép tệp này ảnh hưởng đến dấu mốc và khả năng phân biệt máy. Khi mất DB, bản cài mới sẽ coi hai nội dung khác nhau là xung đột. Lượt tải dở gắn với UUID cũ có thể cần xử lý thủ công.
- Exit code 1 khi có xung đột hoặc lỗi từng tệp, 2 khi tham số dòng lệnh sai. Xem danh sách tệp thiếu SHA và số tệp chỉ thay đổi trên MyCloud trong báo cáo.

## Kiểm thử

```sh
.venv/bin/python -m unittest -v
```

Xem [kết quả và cách chạy benchmark](../docs/phase-5a/README.md) và [bản thực hành trước phần SQLite](../docs/phase-5a/CHECKPOINT.md).
