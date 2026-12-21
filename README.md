# Auto Test

Auto Test là app Android dùng cá nhân, hỗ trợ tham gia cộng đồng **12 testers**: cài, kiểm tra, cập nhật, gỡ app và gửi báo cáo. Bạn tự test từng app bằng tay, công cụ lo các bước lặp lại.

## Tính năng

### 1. Cài app mới
- Đi dọc danh sách "App cần test" và bấm cài trên Google Play, không cần chờ từng app cài xong.
- Chọn được số app cần cài và dung lượng tải tối đa.
- Bỏ qua app đã cài và app trong blacklist. App vượt dung lượng bị đưa vào blacklist.

### 2. Scan: kiểm tra app trên máy
- Tìm app đã rời danh sách test hoặc đang bị chủ app dừng test, rồi đưa vào "Nên gỡ".
- Mở thử app mới hoặc vừa đổi phiên bản trong 15 giây để phát hiện crash, treo, không mở được hoặc tốn quá nhiều RAM.
- Tự đưa app lỗi hoặc quá nặng vào blacklist, có ghi lý do.

### 3. Scan update: cập nhật app
- Kiểm tra từng app đang dùng trên Google Play và bấm cập nhật nếu có bản mới.

### 4. Hỗ trợ test hằng ngày
- **App không hỗ trợ thao tác trên app test.** Bạn phải tự mở và dùng từng app bằng tay.
- Nút nổi đếm thời gian dùng app, đổi màu và kêu chuông khi đủ 30 giây. Chưa đủ 30 giây thì không chụp được.
- Bấm nút máy ảnh để chụp màn hình, đóng các app test, chọn đúng ảnh, gửi báo cáo và chuyển sang app kế tiếp.
- Khi 12 testers hỏi về bản mới, công cụ kiểm tra phiên bản và đính kèm ảnh chứng minh nếu máy đã có bản đó.
- Có nút đưa app đang test vào blacklist.

### 5. Quản lý danh sách app
- Chia thành 4 mục: Đang dùng, Nên gỡ, Blacklist và Lỗi cài.
- Tự blacklist app cài lỗi 3 lần.
- Blacklist thủ công với lý do: quá nhiều quảng cáo, app lỗi hoặc không muốn test. Có thể bỏ blacklist bất cứ lúc nào.
- Đánh dấu "Giữ lại" cho app cá nhân bị gợi ý gỡ nhầm.

### 6. Gỡ app
- Gỡ từng app hoặc gỡ toàn bộ mục "Nên gỡ".

### 7. An toàn khi chạy
- Hiện trạng thái công việc và nút "Dừng" trên màn hình.
- Không tự thao tác bên trong app được test.
- Gặp lỗi khi gửi báo cáo thì dừng lại ở 12 testers để bạn xử lý.

### Yêu cầu
- Android 11 trở lên, đã cài 12 testers và bật quyền Trợ năng.
- Nên cấp thêm quyền đọc lịch sử crash qua adb để phát hiện lỗi chính xác hơn (xem "Cài lên máy" bên dưới).

### Hạn chế
- Chưa tự phát hiện được app có quá nhiều quảng cáo, phải blacklist bằng tay.

## Cài lên máy
1. Mở thư mục này bằng Android Studio và bấm Run.
2. Cấp quyền đọc lịch sử crash (một lần, cấp lại nếu gỡ app):
   ```
   adb shell pm grant com.autotest.autoTest android.permission.DUMP
   ```
3. Mở app, bấm "Trợ năng" và bật Auto Test.
4. Bấm "Scan" hoặc "Cài đặt".
