# 17 — AI-First Süper Zeka & Otonom Ekran Mimarisi (`v3.0.0-17`)

**17** (eski adıyla *SkyDive AI Ultra*), geriye uyumlu (`com.freefall.skydive`), sıfır harici şişkinlikte (yalnızca Android SDK + SQLite), çoklu model yönlendirmeli (**Google Gemini 4**, **NVIDIA NIM `nvapi-...`**, **OpenAI/Yerel Ollama**, **Anthropic Claude**), yerel **RAG**, onaylı **Kalıcı Bellek**, **Guardrail** kalkanı ve **WCAG 2.2 AA Açık/Koyu** arayüze sahip AI-first Android ürünüdür.

---

## 1. Katmanlı Teknik Mimari

```text
+-----------------------------------------------------------------------------------+
| 1. UI & DENEYİM KATMANI (WCAG 2.2 AA · Koyu/Açık Tema · Mobil Sheet / Split-View) |
|    - MainActivity (5 Sekme: Panel, Asistan, Kaynak & Bellek, Araç & Eval, Ayarlar)|
|    - SkyDiveService (1080p Yüzen Alt Panel HUD, 🔄 Model Değiştir, ❓ Neden, 👍/👎)|
|    - DesignTokens (Renk, Tipografi, >=48dp Hedefler, ARIA contentDescription)     |
+-----------------------------------------+-----------------------------------------+
                                          |
                                          v
+-----------------------------------------------------------------------------------+
| 2. AI ORCHESTRATOR & ÇEKİRDEK ANAYASA KATMANI                                     |
|    - MasterPromptConstitution (Radikal Dürüstlük, Hap Bilgi, Bozuk Ses Onarımı,   |
|      Zorunlu Kaynak/Tarih, **VARSAYIMIM BU:**, Kredi/Faiz Netliği, Yüz Kimliği    |
|      Koruma / Feature Locking, Öz-Denetim & Gelişim Notu)                         |
|    - AiOrchestrator (Niyet Sınıflandırma + Çoklu Sağlayıcı Model Router +         |
|      Kota/Token Bitiminde [429/402/503] Otomatik En İyi Aktif Modele Geçiş)       |
+-------------------+---------------------+---------------------+-------------------+
                    |                     |                     |
                    v                     v                     v
+-------------------------+   +-----------------------+   +-------------------------+
| 3. RAG & KALICI BELLEK  |   | 4. ARAÇ KAYIT DEFTERİ |   | 5. GUARDRAILS & EVAL    |
| - RagEngine (Örtüşmeli  |   | - ToolRegistry (10    |   | - Guardrails (Prompt    |
|   Chunking + Türkçe     |   |   Yetki Sınırlı Araç) |   |   Injection İzolasyonu, |
|   BM25/TF-IDF Arama)    |   | - Deterministik       |   |   PII/API Maskeleme,    |
| - Onaylı Bellek, Silme  |   |   Matematik & Kredi   |   |   Finans Onay Kapısı)   |
|   ve JSON Dışa Aktarma  |   |   Faiz Hesaplayıcı    |   | - EvalRunner (8 Altın   |
|                         |   | - Set-of-Mark #ID UI  |   |   Kalite/Güvenlik Testi)|
+------------+------------+   +-----------+-----------+   +------------+------------+
             |                            |                            |
             +----------------------------+----------------------------+
                                          v
+-----------------------------------------------------------------------------------+
| 6. VERİ ERİŞİMİ & SAĞLAYICI ADAPTÖRLERİ                                           |
|    - DatabaseHelper (SQLite seventeen_ai.db v2: sessions, messages, memories,     |
|      rag_documents, rag_chunks, tool_calls, feedback, audit_logs, eval_runs)      |
|    - Sağlayıcılar: Gemini REST + Live WebSocket | NVIDIA NIM (/v1/chat/completions|
|      + <think> ayrıştırıcı + VLM/UI-Ağacı yedekleme) | OpenAI | Anthropic         |
+-----------------------------------------------------------------------------------+
```

---

## 2. Kurulu 7 Süper Yetenek Paketi (`SkillPackRegistry` · `v4.0.0-17-7repos`)

1. **RTK (`rtk-ai/rtk` — Rust Token Killer)**: UI ağacı, RAG ve araç çıktılarındaki ANSI kodlarını, boşlukları ve ardışık tekrarları (`[xN]`) sıkıştırarak girdi token tüketimini %25–%80 azaltır (`🦀 RTK Gain` sayacıyla canlı ölçülür).
2. **Caveman (`JuliusBrussee/caveman`)**: `/caveman` komutu veya yüzen HUD üzerindeki `🪨 Caveman` çipiyle açılır (`OFF`/`FULL`/`ULTRA`). Dolgu cümlelerini siler, önce yanıtı verir ve çıktı tokenlarını ~%65 azaltır.
3. **Superpowers (`obra/superpowers`)**: Kanıta dayalı kök-neden hata ayıklama (*Systematic Debugging*), TDD yaklaşımı, adım adım planlama ve tamamlandı demeden önce doğrulama (*Verification-Before-Completion*).
4. **Karpathy Skills (`multica-ai/andrej-karpathy-skills`)**: *Think Before Coding*, *Simplicity First*, *Surgical Changes* ve *Goal-Driven Execution* kodlama disiplini.
5. **Ponytail (`DietrichGebert/ponytail`)**: `/ponytail` YAGNI kıdemli geliştirici modu (*"En iyi kod hiç yazılmayan koddur"*).
6. **UI/UX Pro Max (`nextlevelbuilder/ui-ux-pro-max-skill`)**: 10 öncelikli tasarım/erişilebilirlik zekası + üst bardaki `🎨 Tema` butonuyla geçiş yapılan 4 küratörlü palet (*AI-Native Indigo*, *Daylight Slate*, *Cyber Emerald*, *Nordic Studio*).
7. **OmniRoute (`cheaper-inference/OmniRoute`)**: Tek OpenAI-uyumlu uç noktadan (`/v1/models` ve `/v1/chat/completions`, varsayılan `:20128`) 300+ ücretsiz ve frontier kombo modele (`omniroute/auto` vb.) kota duyarlı yönlendirme.

---

## 3. Çoklu Sağlayıcı & Kota Bitiminde Otomatik En İyi Modele Geçiş

1. **Google Gemini (`AIza...`)**: `gemini-4-carbon`, `gemini-4-neon`, `gemini-4-argon`, `gemini-helium`, `gemini-3.8-flash` + gerçek zamanlı sesli `gemini-live-1`.
2. **NVIDIA NIM (`nvapi-...` — `https://integrate.api.nvidia.com/v1`)**: `nvidia/nemotron-3.5-super-vl-120b-a12b`, `qwen/qwen3.5-vl-397b-a17b`, `moonshotai/kimi-k2.5`, `meta/llama-3.2-90b-vision-instruct`, `deepseek-ai/deepseek-r1`, `qwen/qwen3-235b-a22b`.
   - Görsel desteklemeyen metin/muhakeme modellerinde `image_url` HTTP 400/422 dönerse, `AiOrchestrator` otomatik olarak **Set-of-Mark `#ID` Erişilebilirlik UI Ağacı** metniyle aynı isteği tekrar gönderir.
3. **Otomatik Yedekleme (`KEY_AUTO_BEST_MODEL = true`)**: Herhangi bir modelde token/kredi bitimi (`402`, `quota`, `insufficient`), hız sınırı (`429`) veya sunucu kesintisi (`503` / 3 hata devre kesici) algılandığında, kullanıcıya hata döndürmeden sıradaki **en yüksek zeka puanlı aktif modele** (sağlayıcılar arası dahil) otomatik geçer.

---

## 3. Derleme ve Doğrulama Komutları

Tek komutla APK derleme, `-Xlint:all -Werror` tip/lint kontrolü ve v1+v2+v3 imzalama:

```bash
cd skydive-apk
./build_apk.sh
```

Çıktılar:
- `skydive-apk/dist/17.apk` (Birincil imzalı APK)
- `skydive-apk/dist/SkyDive-Freefall.apk` (Geriye uyumlu imzalı kopya)

---

## 4. Sorun Giderme (Troubleshooting)

- **"API anahtarı bulunamadı" Uyarısı**: `Ayarlar` sekmesinden `AIza...` (Gemini) veya `nvapi-...` (NVIDIA NIM) anahtarınızı yapıştırıp doğrulama butonuna basın.
- **Model Kotası / Token Bitti (HTTP 429 / 402)**: `Otomatik En İyi Aktif Modele Geç` varsayılan olarak açıktır; hem Gemini hem NVIDIA anahtarı girerseniz biri bittiğinde kesintisiz diğerine geçer. Manuel geçiş için üst bardaki veya yüzen paneldeki `🔄 Model` butonuna dokunun.
- **Otonom Tıklama Çalışmıyor**: Android `Ayarlar -> Erişilebilirlik -> İndirilen Uygulamalar -> 17 Ekran Zekası & Otonom Kontrol` servisini açın ve `Araç & Eval` sekmesinde `Otonom Ekran Kontrolü` yetkisinin `AÇIK` olduğunu doğrulayın.
- **Canlı WebSocket Ses Modu**: Çift yönlü ham PCM WebSocket ses akışı Gemini Live (`AIza...`) gerektirir. Yalnızca NVIDIA (`nvapi-...`) anahtarınız varsa `🧠 Ultra` veya `⚡ Hızlı` modunda `🎙️ Konuş` butonuyla Türkçe sesli komut + sesli yanıt (TTS) tam kapasite çalışır.
