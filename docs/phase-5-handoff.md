# MyCloud — bắt đầu Phase 5

**Mốc 22/11/2026. Phase 4 đã hoàn thành. Phase 5 bắt đầu với luồng đăng nhập trên web.**

> Tài liệu này giữ lại checkpoint Phase 5 ngày 22/11. Quyết định roadmap ngày 13/12 đưa Python CLI đồng bộ một chiều lên Phase 5A sau khi xác minh API transfer hiện tại. Xem `PROJECT_CONTEXT.md` trên máy làm việc và [README](../README.md) cho thứ tự ưu tiên mới; đừng coi các bước bên dưới là tiến độ hiện tại.

Mở checkout của checkpoint Phase 4. Nếu làm việc trên máy này, đọc thêm `AGENTS.md`, `PROJECT_CONTEXT.md` và `HANDOFF.md` ở thư mục gốc. Bật lại `$vibe-wise:learn` trong phiên mới để người học tiếp tục dẫn dắt thiết kế và tự viết một phần nhỏ đã thống nhất.

## Việc đầu tiên

1. Chạy backend theo [hướng dẫn local](../mycloud-backend/README.md) và kiểm tra `GET /api/health`. Dùng tài khoản dev có sẵn hoặc tạo bằng `POST /api/auth/register`.
2. Cùng người học thống nhất cách form React gửi email và mật khẩu, xử lý lỗi và giữ phiên đăng nhập. Kiểm tra đường đi từ trình duyệt đến Spring Boot, gồm cấu hình CORS nếu hai bên chạy khác origin.
3. Tạo Next.js tối giản cho lát cắt đăng nhập. Phần thực hành đề xuất là xử lý submit form và phản hồi từ API.
4. Kiểm thử trong trình duyệt. Sai mật khẩu hiện lỗi `401`. Đăng nhập đúng nhận token và gọi được `GET /api/users/me` để xác nhận đúng tài khoản.

Hợp đồng đã có ở backend

| Request | Response |
| --- | --- |
| `POST /api/auth/login` với JSON `email`, `password` | `200` với `message`, `accessToken`, `tokenType`, `expiresIn`. Sai thông tin trả `401`. |
| `GET /api/users/me` với `Authorization: Bearer <accessToken>` | `200` với `id`, `email`, `firstName`, `lastName`. Token thiếu hoặc không hợp lệ trả `401`. |

## Backend đã có gì

- Tài khoản, JWT và kiểm tra quyền sở hữu. PostgreSQL lưu cây thư mục và metadata file. `GET /api/folders?parentId=…` và `GET /api/files?folderId=…` liệt kê các phần tử trực tiếp trong thư mục. Bỏ query param để xem thư mục gốc.
- API Phase 4 cho phép client lấy URL upload, báo bắt đầu, PUT file thẳng vào S3 rồi báo hoàn tất. Backend kiểm tra dung lượng bằng `HeadObject` và lưu `s3VersionId` khi chuyển sang `READY`. Client ngừng thử lại thì gọi `upload-failed`. GET download ký URL cho đúng phiên bản đã xác nhận.
- Metadata API trả `status` gồm `PENDING`, `UPLOADING`, `READY`, `FAILED`. Bản ghi metadata cũ có thể trả `null`. `lockVersion` bảo vệ cập nhật đồng thời trên PostgreSQL.
- Phase 4 đã được chạy thử với S3 thật, gồm đường thành công và thất bại. Bộ test Maven kiểm tra thêm quyền truy cập, persistence và cập nhật trạng thái đồng thời.

| Muốn xem | Điểm bắt đầu |
| --- | --- |
| Đăng nhập | [AuthController.java](../mycloud-backend/src/main/java/com/mycloud/backend/auth/controller/AuthController.java) |
| Tài khoản đang đăng nhập | [UserController.java](../mycloud-backend/src/main/java/com/mycloud/backend/users/controller/UserController.java) |
| Các route upload, download và trạng thái | [FileController.java](../mycloud-backend/src/main/java/com/mycloud/backend/files/controller/FileController.java) |
| Kiểm tra quyền và chuyển trạng thái | [FileService.java](../mycloud-backend/src/main/java/com/mycloud/backend/files/service/FileService.java) |
| Kiểm thử hai request cập nhật cùng một file | [UploadStateConcurrencyTest.java](../mycloud-backend/src/test/java/com/mycloud/backend/files/controller/UploadStateConcurrencyTest.java) |

## Các lát cắt sau đăng nhập

- Nối đăng ký, danh sách file và thao tác tạo hoặc mở thư mục qua API hiện có.
- Khi người dùng chọn hoặc thả file, giao diện tự thực hiện chuỗi `upload-request → upload-started → PUT S3 → complete`, hiển thị tiến độ và cập nhật danh sách khi file sẵn sàng. Một lần bấm tải xuống kích hoạt cả yêu cầu xin URL lẫn GET tới S3. Kiểm tra S3 CORS khi nối browser upload.
- Cấp lại URL hết hạn cho cùng `fileId` và upload/download cả cây thư mục để sau MVP. `DELETE /api/files/{id}` hiện xóa metadata. Xóa bytes trên S3 và đổi tên file cần được xử lý khi tới phạm vi đó.

Ôn lại kiến thức trước khi bắt đầu nếu cần. [Active recall Phase 4](phase-4-active-recall.md)
