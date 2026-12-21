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

---

STORY
Ứng dụng cá nhân đẩy lên Google play cần trải qua 14 ngày test, vì vậy chúng tôi xây dựng cộng đồng hỗ trợ nhau test app.

Rule của cộng đồng:
Mỗi app nhờ người khác test thì phải test 12 apps cho người khác mỗi ngày.
Ví dụ tôi có 2 apps đang Closed testing thì mỗi ngày tôi cần test 24 apps khác nhau
Cộng đồng cũng ghi rõ rule là:
- Test trên máy thật
- Mỗi app mở tối thiểu 30 giây
- Click ít nhất 3 actions trên app.
- Chụp màn hình, cố gắng không chụp màn hình giống nhau ở 2 ngày liên tiếp
- Upload ảnh báo cáo

Chúng tôi có 1 ứng dụng tên là 12 testers, trong ứng dụng đó có danh sách các apps

Ứng dụng này cần làm gì?
Thay thế cho dino-helper (đang là bán tự động) để tự động hoàn toàn việc thao tác trên app
ứng dụng chỉ chạy trên điện thoại android, không publish lên Google play

Công nghệ gì để code:
Không bắt buộc, dựa vào scope để quyết định

Tính năng nice to have:
- Cần một danh sách để report các apps
+ Danh sách gợi ý các app nên gỡ (App không còn xuất hiện trên danh sách test nữa) 
+ Danh sách các app mở quá nhiều quảng cáo -> nên gỡ
+ Danh sách các app không thể mở được, lỗi -> gỡ
+ danh sách các app quá nặng không thể tải được hay ngốn quá nhiều CPU -> gỡ

Thêm chúng vào black list tự động để không test lại trong tương lai, tôi có thể quản lý và mở black list nếu cần

---
## Auto Test: app quản lý (Kotlin native, package `com.autotest.autoTest`)
App chỉ quản lý app cần test. Việc test app do người dùng làm bằng tay.

- **Cài đặt**: chọn số app mới và dung lượng tối đa, rồi công cụ đi dọc "App cần test", bấm cài đúng số app đó trên Google Play mà không chờ cài xong (Google Play cài ngầm).
- **Scan update**: mở trang Google Play của từng app trong "Đang dùng", có nút Cập nhật thì bấm (Google Play cập nhật ngầm). Khoảng 4 giây mỗi app.
- **Scan** (nên chạy trước khi đi ngủ, cắm sạc; không cài gì):
  1. Đọc mục "App đã tải" của 12 testers. App cài từ Google Play mà không có ở đó và cũng không có trong "App cần test" (hoặc chủ app đang dừng test) thì vào "Nên gỡ". App cá nhân bị gợi ý nhầm: chọn "Giữ lại".
  2. Mở mỗi app có phiên bản chưa kiểm tra trong 15 giây (app đã đạt chỉ được mở lại khi đổi phiên bản) (không chạm gì), chờ cả app Google Play đang cài dở. Crash/treo 2 lần hoặc quá nặng thì vào blacklist. Cài quá 30 phút chưa xong thì vào "Lỗi cài", lỗi 3 lần thì vào blacklist.
- **Gỡ / Gỡ toàn bộ**: tự động gỡ một app, hoặc mọi app trong "Nên gỡ".

### Test hằng ngày (thay dino-helper)
1. Trong trang Báo cáo của 12 testers, bấm "Test App". App mở ra, nút nổi hiện số giây đã dùng (cam: chưa đủ 30 giây, xanh: đủ) và kêu chuông báo thức 3 giây khi đủ 30 giây.
2. Tự test app bằng tay, rồi bấm nút máy ảnh. Không muốn test app này nữa thì bấm nút đỏ bên dưới để đưa vào blacklist.
3. Auto Test chụp màn hình, đóng các app test trong đa nhiệm (trừ 12 testers và app cá nhân), về 12 testers, chọn đúng ảnh vừa chụp (so theo giờ chụp), chờ tải lên rồi bấm "Gửi & test app kế tiếp". Nếu trang Báo cáo có ô "Đã cập nhật bản mới": máy đã có đúng bản đó thì công cụ chụp thêm ảnh phiên bản trong Thông tin ứng dụng, đính kèm và tích ô; chưa có thì hỏi Google Play: có bản mới thì bấm cập nhật rồi dừng để test lại, không có thì máy đã mới nhất nên vẫn gửi báo cáo, chỉ không tích ô. Có lỗi thì dừng lại ở 12 testers, không gửi.

### Cài lên máy
1. Mở thư mục này bằng Android Studio và bấm Run.
2. Cấp quyền đọc lịch sử crash (một lần, cấp lại nếu gỡ app):
   ```
   adb shell pm grant com.autotest.autoTest android.permission.DUMP
   ```
3. Mở app, bấm "Trợ năng" và bật Auto Test.
4. Bấm "Scan" hoặc "Cài đặt".
