# Active recall — Phase 4 MyCloud

Trả lời bằng trí nhớ trước. Với câu về một request, nêu ai gửi, gửi đến đâu, dữ liệu nào đi qua và trạng thái file sau đó. Đánh dấu câu còn mơ hồ rồi đối chiếu code hoặc tự chạy lại bằng một file test.

## 1. S3 và mô hình dữ liệu

1. PostgreSQL giữ những thông tin nào của một file? Bytes của file nằm ở đâu?
2. Bucket, object, object key và version ID có vai trò gì? Cần những giá trị nào để chỉ đến chính xác một phiên bản?
3. Ai đặt quy tắc `users/<ownerId>/objects/<fileId>`? Vì sao MyCloud dùng UUID trong key?
4. Nếu đổi tên hoặc di chuyển một file trong cây thư mục MyCloud, phần nào của mô hình dữ liệu thay đổi? Có cần đổi object key theo tên hiển thị không?
5. S3 thể hiện các đoạn phân cách bằng dấu `/` thế nào? Một thư mục MyCloud rỗng được biểu diễn ở đâu?
6. Versioning được bật ở cấp nào? PUT lần thứ hai vào cùng key tạo ra điều gì? Object có từ trước khi bật versioning có version ID nào?
7. Với bucket bật versioning, thao tác xóa theo key tạo gì? GET theo key hành xử thế nào khi phiên bản hiện tại là delete marker?

## 2. URL ký sẵn, cấu hình và quyền

8. `PutObjectRequest.builder().bucket(...).key(...).build()` tạo ra gì? Dòng nào mới tạo URL?
9. `PresignedPutObjectRequest` mang những thông tin nào? Vì sao dùng `.url().toString()` để trả URL và `.expiration()` để trả thời điểm hết hạn?
10. Việc tạo URL có gửi nội dung lên S3 không? Bạn sẽ kiểm tra điều đó thế nào ngay sau `upload-request`?
11. Vì sao bucket có thể để private mà Postman vẫn PUT và GET được qua URL ký sẵn? Người có URL có thể làm gì trong thời gian URL còn hiệu lực?
12. Phân biệt MyCloud JWT và AWS credentials. Mỗi thứ được dùng ở đoạn nào trong luồng upload?
13. Java SDK lấy bucket, Region và credentials local từ đâu? Bạn kiểm tra gì nếu IntelliJ chạy được app nhưng ký URL báo thiếu cấu hình hoặc credentials?
14. `contentType` hiện được lưu ở đâu? Nếu bổ sung nó vào chữ ký, request PUT sẽ phải gửi header như thế nào?

## 3. Upload và xác nhận

15. Vẽ luồng từ lúc người dùng chọn file tới lúc `READY`. Ghi method, đích đến và credential của từng request.
16. Client biết `name`, `sizeBytes` và `contentType` từ khi nào? Nó gửi bytes thật ở bước nào?
17. Trong `FileService.requestUpload`, `newFile` kiểm tra những điều kiện gì? `create` dùng lại phần nghiệp vụ nào?
18. `prepareUpload` thay đổi gì trên entity? Bước nào mới yêu cầu JPA lưu thay đổi xuống database?
19. Vì sao `UploadRequestResponse` cần ba trường `fileId`, `uploadUrl` và `expiresAt`? Trường nào lấy từ `FileMetadata`, trường nào lấy từ kết quả ký?
20. Vì sao `upload-started` và `complete` là POST còn request gửi bytes cho S3 là PUT? Request nào có body nhị phân?
21. Một file ở `PENDING` hoặc `UPLOADING` đã chắc chắn có object trên S3 chưa? Một PUT thành công đã đủ để MyCloud trả `READY` chưa?
22. `HeadObject` cung cấp gì cho `completeUpload`? Kiểm tra `contentLength` chứng minh được điều gì nếu có hai file bằng nhau về kích thước?
23. Giá trị Java `null`, chuỗi trắng và chuỗi `"null"` khác nhau ra sao? Tại sao cả ba đều bị loại khi xử lý S3 version ID?
24. PostgreSQL chờ 8 byte, S3 trả 0 byte. API trả gì, trạng thái còn gì và bạn sẽ kiểm tra tab nào trong Postman trước?

## 4. Retry, trạng thái và cập nhật đồng thời

25. Vẽ các chuyển trạng thái từ `PENDING`, `UPLOADING`, `READY`, `FAILED`. Vì sao backend còn cho phép hoàn tất trực tiếp từ `PENDING`?
26. PUT lỗi một lần và URL vẫn dùng được. Client có thể thử lại bằng gì? Khi nào client mới nên gọi `upload-failed`?
27. URL đã hết hạn trước khi PUT thành công. Phiên bản hiện tại có cấp lại URL cho cùng file không? Gọi `upload-request` lần nữa có tác dụng gì?
28. Gọi lại `upload-started` khi đã `UPLOADING`, `complete` khi đã `READY`, hoặc `upload-failed` khi đã `FAILED` cho kết quả gì? Trong mỗi trường hợp có ghi DB lại không?
29. `complete` đọc `UPLOADING` rồi đợi S3. Trong lúc đó `upload-failed` đã lưu `FAILED`. Nếu bỏ optimistic locking, điều gì có thể xảy ra khi `complete` tiếp tục?
30. Hibernate dùng `@Version` và `lockVersion` để phát hiện bản đọc cũ thế nào? Khi xảy ra xung đột, backend trả status nào và database giữ trạng thái nào?
31. Phân biệt optimistic locking với pessimistic locking trong tình huống hai request cùng đổi trạng thái. Giữ khóa trong lúc chờ S3 có ảnh hưởng gì?
32. `lockVersion` và `s3VersionId` đại diện cho phiên bản của cái gì? Vì sao thay đổi trạng thái trên PostgreSQL có thể chỉ thay đổi một trong hai?
33. Khi nâng cấp DB cũ, script phải xử lý constraint trạng thái và `lock_version` thế nào? Chạy lại script có được đặt lại giá trị version đã tăng không?

## 5. Download, API và kiểm thử

34. Từ một `fileId` đang `READY`, client phải gửi những request nào để nhận bytes? Response của API MyCloud chứa URL hay nội dung file?
35. `HeadObject` và `GetObject` khác nhau thế nào? Nếu upload URL còn hạn và có một PUT mới cùng key sau `READY`, download của MyCloud lấy bản nào? GET bỏ `versionId` sẽ lấy bản nào?
36. Phân biệt trách nhiệm của `FileController`, `FileService`, các service S3 và `FileMetadata`. Code nào quyết định một file được tải xuống?
37. `requestUpload` trả DTO cho controller, còn `requestDownload` trả chuỗi. Controller tạo response của hai endpoint thế nào? Vì sao `FileResponse` dùng cho xem metadata?
38. Thông báo trong `DownloadUrlSigningException`, log của handler và JSON gửi client phục vụ ai? `super(reason, cause)` giữ lại thông tin gì?
39. Khi S3 trả 404 cho HEAD, `S3ObjectMetadataService` chuyển thành gì? Nếu HEAD lỗi quyền hạn hoặc SDK, service báo lỗi theo đường nào?
40. Dự đoán mã HTTP khi thiếu JWT, dùng JWT của chủ khác, dùng UUID không tồn tại, tải file chưa `READY` hoặc gặp lỗi ký URL phía backend.
41. Tại sao một file cũ có thể trả `status: null`? Điều gì xảy ra với bytes trên S3 khi gọi `DELETE /api/files/{id}` hiện tại?
42. Thiết kế một bài test Postman cho luồng thành công và một bài cho luồng thất bại. Bạn kiểm tra bytes tải về, quyền truy cập và trạng thái cuối ở đâu?
43. Test cập nhật đồng thời dùng PostgreSQL thật và giả lập HEAD. Mỗi phần giúp kiểm chứng điều gì? Bài test live S3 chứng minh thêm điều gì?
44. Khi người dùng thả file lên giao diện, đoạn nào sẽ tự gọi các API trước đây bạn chạy bằng tay? Cần biết thêm gì để hỗ trợ thư mục lồng nhau, thư mục rỗng và lỗi một phần khi upload cả cây?
