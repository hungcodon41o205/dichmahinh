# Ứng Dụng Dịch Phụ Đề Màn Hình (Screen Subtitle Translator)

Ứng dụng desktop (Python + Tkinter + OpenCV + EasyOCR/Tesseract) giúp quét vùng phụ đề bất kỳ trên màn hình (phim, video YouTube, game, livestream, họp trực tuyến...) theo thời gian thực và hiển thị bản dịch nổi (always-on-top) ngay trên màn hình.

## Tính năng chính

- **Chọn vùng quét trực quan**: Kéo chuột trên màn hình để chọn chính xác khu vực chứa phụ đề.
- **Tối ưu hiệu năng bằng Frame Diff**: Chỉ chạy OCR khi khung hình vùng phụ đề thực sự thay đổi, kết hợp ngưỡng tương đồng văn bản để tránh nhấp nháy và gọi dịch dư thừa.
- **Hỗ trợ nhiều bộ OCR**:
  - `EasyOCR` (mặc định, hỗ trợ đa ngôn ngữ: Anh, Nhật, Hàn, Trung, Pháp, Đức, Việt..., có tùy chọn GPU).
  - `Tesseract OCR` (nhẹ, nhanh nếu đã cài Tesseract trên máy).
- **Nhiều nhà cung cấp dịch thuật + Bộ nhớ đệm LRU**:
  - `Google Translate` (miễn phí, không cần API key).
  - `OpenAI-compatible API` (OpenAI, DeepSeek, Groq, Ollama local...).
  - `LibreTranslate` (self-hosted hoặc public).
- **Khung phụ đề nổi (Overlay)**: Luôn nổi trên cùng, bán trong suốt, kéo thả di chuyển vị trí, thay đổi kích thước chiều ngang, tùy chỉnh cỡ chữ, độ mờ và bật/tắt văn bản gốc.
- **Lưu lịch sử & cấu hình tự động** vào `config.json`.

## Cài đặt

Yêu cầu Python 3.10+.

```bash
pip install -r requirements.txt
```

> Lưu ý: Lần đầu chạy với `EasyOCR`, thư viện sẽ tự tải model nhận diện ngôn ngữ đã chọn.

## Chạy ứng dụng

```bash
python main.py
```

### Hướng dẫn nhanh

1. Nhấn **Chọn vùng phụ đề**, kéo chuột khoanh vùng nơi phụ đề xuất hiện trên video/game.
2. Chọn **Ngôn ngữ gốc (OCR)** và **Dịch sang** (mặc định `en` -> `vi`).
3. Nhấn **▶ Bắt đầu dịch**.
4. Kéo khung phụ đề nổi đến vị trí bạn muốn; có thể kéo góc dưới phải `◢` để thay đổi độ rộng.

## Chạy kiểm thử

```bash
python -m pytest tests -v
```
