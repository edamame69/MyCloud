# Phase 5A · Kết quả đo trên máy

Python CLI gọi Spring Boot và PostgreSQL thật qua localhost. Dịch vụ HTTP trong RAM mô phỏng lưu trữ có phiên bản, PUT, HEAD và GET. Nó kiểm tra SHA-256, không kiểm tra chữ ký của URL. Kết quả phản ánh cấu hình thử nghiệm cục bộ. Tốc độ trên S3 thật còn phụ thuộc vùng và đường truyền.

## Tải thư mục mới

Mỗi lần tải 200 tệp × 64 KiB, chia vào 10 thư mục con và 1 thư mục rỗng. Thử 1–32 worker với cùng mã nguồn, thay đổi giới hạn số tệp xử lý đồng thời. Warm-up 32 tệp, xáo thứ tự mức tải trong từng vòng, mỗi lượt dùng đích trống và tiến trình CLI mới. Số liệu là trung vị của 3 lần cho từng cột. CPU tính theo giây CPU của CLI. RSS là đỉnh bộ nhớ của tiến trình CLI, bao gồm các thư viện đã nạp.

| Worker | Giây | Tệp/s | MiB/s | CPU (s) | RSS (MiB) | Chuẩn bị (ms) | PUT (ms) | Xác nhận (ms) |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 1.422 | 140.640 | 8.790 | 0.281 | 47.910 | 2.351 | 0.460 | 2.923 |
| 2 | 0.649 | 308.300 | 19.269 | 0.257 | 48.690 | 2.377 | 0.427 | 2.289 |
| 4 | 0.402 | 497.500 | 31.094 | 0.303 | 50.050 | 2.566 | 0.513 | 2.618 |
| 8 | 0.379 | 527.440 | 32.965 | 0.317 | 51.450 | 8.086 | 0.566 | 2.668 |
| 16 | 0.430 | 465.190 | 29.074 | 0.347 | 54.470 | 19.004 | 0.630 | 6.611 |
| 32 | 0.449 | 445.300 | 27.831 | 0.369 | 59.590 | 32.848 | 0.793 | 22.410 |

**8 worker đạt trung vị cao nhất trong các mức thử**, tăng 3.75× so với 1 worker. Ba lần ở mức này mất 0.368, 0.379, 0.407 giây. CLI mặc định dùng 4 worker. Cấu hình đo được gồm Darwin arm64, 8 lõi, RAM 16 GiB, Python 3.14.3, PostgreSQL 18.3. Mỗi lần tải mới có 635 yêu cầu từ CLI gồm 23 GET, 12 POST tạo thư mục và 200 bộ ba chuẩn bị, PUT, xác nhận. Backend gửi thêm 200 HEAD. Tất cả 18 lượt tải ban đầu có 0 lỗi và 0 xung đột.

Ba cột cuối là trung vị của thời gian trung bình mỗi lượt gọi HTTP đến lúc nhận phản hồi đầu tiên. Khi tăng từ 8 lên 32 worker, thời gian chuẩn bị tăng từ 8.09 lên 32.85 ms và thời gian xác nhận tăng từ 2.67 lên 22.41 ms. PUT vẫn dưới 1 ms. Độ trễ tăng tập trung ở hai bước API. Backend khóa theo tài khoản khi đặt chỗ cho tên tệp. Cần đo riêng thời gian chờ khóa để xác định phần đóng góp của PostgreSQL.

## Đồng bộ lại 10.000 tệp

Một lần chạy cho mỗi tình huống, 4 worker, 1 KiB/tệp. Sau lần đầu, giữ nguyên dữ liệu rồi thay nội dung mỗi tệp thứ 10 với cùng kích thước. Các lần sau chạy trong tiến trình mới, dùng lại SQLite và cùng thư mục đích. CLI đọc lại toàn bộ nội dung trước khi so sánh.

| Kịch bản | Giây | PUT | Byte tải lên | Tổng request CLI | Tệp đối chiếu | Lỗi |
|---|---:|---:|---:|---:|---:|---:|
| Tải mới | 22.995 | 10,000 | 10,240,000 | 30,035 | 10,000 | 0 |
| Giữ nguyên | 1.278 | 0 | 0 | 23 | 10,000 | 0 |
| Sửa 10% | 3.377 | 1,000 | 1,024,000 | 3,023 | 10,000 | 0 |

**Kiểm chứng.** Đo từ lúc quét DFS đến khi xử lý xong tệp cuối, gồm ánh xạ thư mục, lấy danh sách, băm, mạng và ghi SQLite. Đăng nhập, tạo dữ liệu, tạo đích thử và kiểm tra sau đo nằm ngoài đồng hồ. Sau mỗi lượt, chương trình xin URL tải xuống qua API MyCloud, tải từng tệp về và so sánh byte cùng SHA-256 với bản gốc. Trong toàn bộ 23 lượt có 34.000 lần đối chiếu thành công, bao gồm các lần đọc lặp lại cùng tệp.

## Resume · XYZ

- Increased median sync throughput **3.75× (141 to 527 files/s)** by implementing bounded Python concurrency and benchmarking six worker counts across 18 local runs of 200 × 64 KiB files with Spring Boot, PostgreSQL, and simulated object storage.
- Reduced uploaded bytes by **90%** versus a full re-upload in a 10,000-file local benchmark with 10% of files modified by implementing SHA-256 comparisons and per-device SQLite sync history. Verified all 10,000 files by downloading and comparing their contents.

Dữ liệu từng lượt nằm trong [measurements.json](measurements.json) và [scale.json](scale.json). [Mã đo](../../mycloud-cli/benchmark/run.py) ghi cả thời gian CPU, RSS, số request theo loại và độ trễ API. [Hướng dẫn chạy lại](../../mycloud-cli/benchmark/README.md).
