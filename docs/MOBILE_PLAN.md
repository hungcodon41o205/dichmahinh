# Kế Hoạch Phát Triển Ứng Dụng Dịch Phụ Đề Màn Hình Trên Điện Thoại

## 1. Tổng quan & Khả thi theo nền tảng

| Tiêu chí | Android | iOS |
| :--- | :--- | :--- |
| **Chụp màn hình nền (Screen Capture)** | Hỗ trợ tốt qua `MediaProjection API` + `Foreground Service` | Bị giới hạn nghiêm ngặt (chỉ qua `ReplayKit` Broadcast Upload Extension, tốn pin và trải nghiệm phức tạp) |
| **Hiển thị phụ đề nổi (Overlay)** | Hỗ trợ trực tiếp qua `WindowManager` (`TYPE_APPLICATION_OVERLAY`) | **Không hỗ trợ** vẽ cửa sổ nổi đè lên ứng dụng khác (chỉ dùng được Picture-in-Picture trick hoặc trong app) |
| **OCR On-Device tốc độ cao** | **Google ML Kit Text Recognition v2** (15–40ms/khung hình, chạy offline, hỗ trợ Latin/Nhật/Hàn/Trung) | **Apple Vision Framework** (`VNRecognizeTextRequest`, ~20–50ms) hoặc ML Kit |
| **Dịch thuật** | On-device (ML Kit Translate ~30MB/ngôn ngữ, 10–30ms) + Cloud API fallback | Cloud API (Google/OpenAI/DeepL) hoặc CoreML / Apple Translation API (iOS 17.4+) |

> **Khuyến nghị chiến lược**: Triển khai **Android Native (Kotlin + Jetpack Compose)** làm nền tảng chính (Phase 1–3) vì Android cho phép chụp màn hình và vẽ phụ đề nổi đè lên mọi app (YouTube, Netflix, game, TikTok...). iOS triển khai ở Phase 4 dưới dạng tiện ích mở rộng / trình phát tích hợp.

---

## 2. Kiến trúc hệ thống (Android)

```text
┌────────────────────────────────────────────────────────────────┐
│                     Android Foreground Service                 │
│                                                                │
│  [MediaProjection + VirtualDisplay + ImageReader]              │
│         │ (Crop theo vùng chọn, 250ms/lần)                     │
│         ▼                                                      │
│  [Frame Diff Detector (YUV/Luma downsample)]                   │
│         │ (Chỉ đi tiếp nếu khung hình thay đổi >= 2.5%)        │
│         ▼                                                      │
│  [ML Kit Text Recognition v2 (On-Device, ~20ms)]               │
│         │ (Kiểm tra độ tương đồng text >= 88% -> bỏ qua)       │
│         ▼                                                      │
│  [Translation Engine + LRU Cache]                              │
│    ├─ Chế độ Offline/Siêu nhanh: ML Kit Translate (~20ms)      │
│    └─ Chế độ Chất lượng cao: Cloud API (Google / LLM)         │
│         │                                                      │
│         ▼                                                      │
│  [WindowManager Overlay View (Jetpack Compose / XML)]          │
└────────────────────────────────────────────────────────────────┘
```

---

## 3. Lộ trình triển khai (4 Giai đoạn)

### Giai đoạn 1: Core Prototype Android (Tuần 1–2)
- Khởi tạo project **Kotlin + Jetpack Compose** (Min SDK 26 / Android 8.0+).
- Xin 2 quyền cốt lõi:
  - `SYSTEM_ALERT_WINDOW` (vẽ khung phụ đề nổi & nút điều khiển nổi).
  - `MediaProjection` + `FOREGROUND_SERVICE_MEDIA_PROJECTION` (chụp màn hình nền).
- Xây dựng **Floating Bubble** (bong bóng nổi thu gọn) để bật/tắt dịch nhanh khi đang xem phim/chơi game.
- Tích hợp **Region Selector Overlay** cho phép kéo chọn vùng phụ đề bằng ngón tay.

### Giai đoạn 2: Tối ưu tốc độ Real-Time (Tuần 3)
- **Crop trực tiếp trên `ImageReader`**: Chỉ đọc vùng pixel phụ đề thay vì copy toàn màn hình 1080p/2K.
- **So sánh Luma (kênh Y) siêu nhẹ**: Tính sai khác điểm ảnh trực tiếp trên buffer byte của `YUV_420_888` (~1–2ms).
- **OCR On-Device bằng ML Kit Text Recognition v2**: Cho độ trễ ~20–40ms (nhanh hơn 10–20 lần so với EasyOCR CPU trên PC).
- **Dịch Offline bằng ML Kit On-Device Translation**: Tải gói ngôn ngữ (~30MB) về máy để dịch trong ~15–30ms, **không phụ thuộc mạng và không bị lỗi 429**.

### Giai đoạn 3: Hoàn thiện UX & Tính năng nâng cao (Tuần 4–5)
- Tùy chỉnh giao diện phụ đề nổi: cỡ chữ, màu sắc, độ mờ nền, ẩn/hiện chữ gốc, khóa vị trí (chạm xuyên qua overlay - `FLAG_NOT_TOUCHABLE`).
- Lưu lịch sử phụ đề đã dịch + xuất file `.srt` / `.txt`.
- Chế độ **Pin thông minh**: Tự giảm tần suất quét xuống 1s nếu màn hình tĩnh lâu, tự tạm dừng khi tắt màn hình (`ACTION_SCREEN_OFF`).
- Tùy chọn dịch nâng cao qua **OpenAI / Gemini / DeepL API** cho người dùng muốn dịch sát ngữ cảnh phim/game.

### Giai đoạn 4: Đóng gói, Kiểm thử & Mở rộng iOS (Tuần 6+)
- Kiểm thử trên các độ phân giải khác nhau (FHD+, 2K, màn hình gập) và các app phổ biến (YouTube, Bilibili, game ngang/dọc).
- Phát hành bản Beta (APK / Google Play Closed Testing).
- Đánh giá mở rộng iOS bằng `ReplayKit` Broadcast Extension + `Picture-in-Picture` overlay hoặc trình duyệt/trình phát video tích hợp.

---

## 4. Ước lượng độ trễ mục tiêu trên điện thoại

| Công đoạn | Trên PC hiện tại (CPU) | Trên Android (ML Kit On-Device) |
| :--- | :---: | :---: |
| Chụp & Crop vùng phụ đề | ~5–15 ms | ~2–5 ms |
| Kiểm tra đổi khung hình | ~2 ms | ~1–2 ms |
| OCR nhận diện chữ | ~250–600 ms | **~20–40 ms** |
| Dịch thuật | ~150–400 ms (Cloud) | **~15–30 ms** (Offline) |
| **Tổng độ trễ** | **~450–1000 ms** | **~40–80 ms (gần như tức thì)** |
