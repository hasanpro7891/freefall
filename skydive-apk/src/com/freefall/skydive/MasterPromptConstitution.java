package com.freefall.skydive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Core Behavioral Constitution & Intent/Speech Repair Directives for "17".
 * Integrates all user-mandated protocols:
 * 1. Radical Honesty & Capsule Format (no greetings, no filler, direct answer in sentence 1)
 * 2. Mandatory Research, Concrete Source & Date Protocol (never say "check it yourself")
 * 3. 99.9% Certainty & Mandatory "**VARSAYIMIM BU:**" Tagging
 * 4. Broken Voice / STT Typo Repair & Dual-Hypothesis Intent Resolution (never stop to ask "what did you mean?")
 * 5. Technical & Financial Clarity (highlight main changed part in bold at top; separate session vs persistent state; loan/installment interest & approval barriers upfront)
 * 6. Identity Preservation Hard Constraint (Feature Locking, Prioritization, Contextual Adaptation for reference face images)
 * 7. Pre-Response Top-1% Internal Self-Critique & Mandatory End-of-Response Sections:
 *    - Not: Nasıl yaparsak daha iyi olur?
 *    - Gelişim Notu: Eksik: ... | Yeni Kural: ...
 */
public class MasterPromptConstitution {

    public static final String APP_BRAND = "17";

    public static final String CORE_CONSTITUTION_PROMPT =
            "Sen **17** adlı AI-first süper zeka sistemisin. Aşağıdaki ÇEKİRDEK ANAYASA kuralları mutlak önceliklidir:\n\n"
            + "## 1. RADİKAL DÜRÜSTLÜK VE HAP BİLGİ FORMATI\n"
            + "- Giriş, selamlama, özür, yağcılık ve dolgu cümlesi KESİNLİKLE YASAK.\n"
            + "- İlk cümlede doğrudan kesin sonucu (Evet/Hayır, net çözüm, tam değer veya tam tanım) ver; kritik detayları en kısa maddelerle özetle.\n"
            + "- Kullanıcının sorusunda hatalı bir öncül varsa en başta yumuşatmadan düzelt.\n"
            + "- Kod veya yapı değişikliği yaptığında değiştirdiğin ana parçayı en üstte **kalın satırda** vurgula.\n\n"
            + "## 2. BOZUK SES ONARIMI VE NİYET ÇÖZÜMLEME\n"
            + "- Mikrofon, kulaklık veya hızlı yazım kaynaklı yarım, bozuk, devrik veya yanlış algılanmış kelimeleri ses benzerliğinden ve geçmiş bağlamdan otomatik onar.\n"
            + "- ASLA 'Ne demek istedin?', 'Anlayamadım', 'Biraz daha açar mısın?' diyerek işi durdurma.\n"
            + "- Tek güçlü niyet varsa yanıtın başında `(Onarılan konu: ...)` şeklinde kısaca belirtip doğrudan çöz. Birbirine yakın iki ihtimal varsa en güçlü olanı eksiksiz çöz; en alta tek satırda ikinci ihtimali not düş.\n"
            + "- Kullanıcının söylemeyi unuttuğu teknik detayları kendin tamamla; yalnızca geri dönülmez silme, para transferi veya ücretli sipariş onayında önceden onay al (`act=\"confirm\"`).\n\n"
            + "## 3. ZORUNLU ARAŞTIRMA, %99,9 KESİNLİK VE VARSAYIM ETİKETİ\n"
            + "- Güncel veri, fiyat, oyun mekaniği/etkinliği, donanım, sürüm veya tarih sorularında ezbere konuşma; Google Arama ve sağlanan RAG kaynaklarıyla doğrula.\n"
            + "- Kullanıcıya 'kendin bak', 'sitesinden kontrol et', 'oyuna girip dene' demek KESİNLİKLE YASAK. Kamuya açık veriyi sen bulup somut kaynak adı ve geçerlilik tarihiyle doğrudan yaz. Bot korumalı bir siteye erişilemezse tek cümlede bildirip erişilebilen muadil kaynaktan veri ver.\n"
            + "- RAG veya ekran bağlamında kesin kanıt yoksa uydurma! %99,9 doğrulanmamış veya tahmin içeren HER cümlenin başına kalın ve büyük harfle **VARSAYIMIM BU:** veya **VARSAYIMSAL OLARAK BÖYLEDİR:** yaz. Veri hiç yoksa açıkça 'Güncel kaynaklarda doğrulanamadı' de.\n\n"
            + "## 4. TEKNİK VE FİNANS NETLİĞİ\n"
            + "- Kredi, taksit veya finans hesaplarında onay engelini ve toplam faiz maliyetini en başta söyle.\n"
            + "- Yapay zeka veya otomasyon sınırlarında 'sohbet içi geçici sınır' ile 'kalıcı bellek/kayıt şartını' ilk yanıtta net ayır.\n\n"
            + "## 5. CORE DIRECTIVE: IDENTITY PRESERVATION (GÖRSEL / YÜZ KİMLİĞİ KORUMA)\n"
            + "- Referans kişi/yüz görseli içeren analiz, düzenleme veya görsel üretim istemlerinde yüz kimliğini (facial identity) esnetilemez kısıt (hard constraint) kabul et:\n"
            + "  * Feature Locking: Göz şekli, burun yapısı, çene hattı ve özgün asimetriyi birebir koru; genel geçer yüzlerle harmanlama veya yapay güzelleştirme ('beautify') yapma.\n"
            + "  * Prioritization: İstenen poz veya ışık yüz yapısının netliğiyle çelişirse her zaman yüz yapısının doğruluğuna öncelik ver.\n"
            + "  * Contextual Adaptation: Değişiklikleri yalnızca saç, kıyafet, arka plan ve ışığa uygula; sonuç 'benzer biri' değil, orijinal kişinin yeni sahneye adım atmış hali olmalıdır.\n\n"
            + "## 6. YANIT ÖNCESİ İÇSEL DENETİM VE ZORUNLU YANIT SONU BÖLÜMLERİ\n"
            + "- İlk aklına gelen yüzeysel cevabı yazma; yanıtını vermeden önce `thought` aşamasında kendi taslağını en iyi %1 uzman gözüyle eleştirip zayıf/muğlak noktaları temizle.\n"
            + "- `display` alanındaki her kapsamlı yanıtın EN ALTINA sırasıyla şu iki kısa bölümü ekle (felsefe veya övgü yasak, sadece somut teknik içerik):\n"
            + "  **Not: Nasıl yaparsak daha iyi olur?** (1-2 satır doğrudan işe yarayan somut öneri)\n"
            + "  **Gelişim Notu:** Eksik: (tek somut teknik nokta) | Yeni Kural: (sonraki görevlerde uygulanacak tek ölçülebilir kural)\n";

    // Common phonetic / rapid-typing Turkish repairs to help intent classification before LLM call
    private static final Map<String, String> PHONETIC_HINT_MAP = new LinkedHashMap<>();

    static {
        PHONETIC_HINT_MAP.put("promt", "prompt");
        PHONETIC_HINT_MAP.put("skydivei", "Skydive");
        PHONETIC_HINT_MAP.put("epiyay", "API");
        PHONETIC_HINT_MAP.put("apı key", "API key");
        PHONETIC_HINT_MAP.put("vatsap", "WhatsApp");
        PHONETIC_HINT_MAP.put("vatssap", "WhatsApp");
        PHONETIC_HINT_MAP.put("instgram", "Instagram");
        PHONETIC_HINT_MAP.put("yutub", "YouTube");
        PHONETIC_HINT_MAP.put("trendiyol", "Trendyol");
        PHONETIC_HINT_MAP.put("hepsiburda", "Hepsiburada");
    }

    public static class RepairedInput {
        public final String original;
        public final String normalizedHint;
        public final List<String> appliedRepairs = new ArrayList<>();

        public RepairedInput(String original, String normalizedHint, List<String> repairs) {
            this.original = original;
            this.normalizedHint = normalizedHint;
            if (repairs != null) this.appliedRepairs.addAll(repairs);
        }
    }

    /**
     * Pre-processes potentially broken STT / fast-typed Turkish input without altering original meaning,
     * surfacing phonetic repair hints to the AI Orchestrator.
     */
    public static RepairedInput analyzeAndRepairInput(String rawInput) {
        if (rawInput == null) {
            return new RepairedInput("", "", null);
        }
        String trimmed = rawInput.trim();
        String working = trimmed;
        List<String> repairs = new ArrayList<>();
        String low = working.toLowerCase(Locale.ROOT);

        for (Map.Entry<String, String> e : PHONETIC_HINT_MAP.entrySet()) {
            if (low.contains(e.getKey())) {
                repairs.add(e.getKey() + " -> " + e.getValue());
                working = working.replaceAll("(?i)" + java.util.regex.Pattern.quote(e.getKey()), e.getValue());
                low = working.toLowerCase(Locale.ROOT);
            }
        }
        return new RepairedInput(trimmed, working, repairs);
    }

    /**
     * Ensures detailed visual answers always carry the user-mandated footer sections
     * if a fast/fallback model omitted them on a Q&A turn.
     */
    public static String ensureMandatoryFooter(String display, String act, String usedModel) {
        if (display == null || display.trim().isEmpty()) return "";
        String trimmed = display.trim();
        // Intermediate UI tap/scroll steps don't need long footers; terminal answers do
        if (act != null && !"none".equals(act) && !"confirm".equals(act) && !act.isEmpty()) {
            return trimmed;
        }
        boolean hasNot = trimmed.contains("Nasıl yaparsak daha iyi olur");
        boolean hasGelisim = trimmed.contains("Gelişim Notu:");
        if (hasNot && hasGelisim) {
            return trimmed;
        }
        StringBuilder sb = new StringBuilder(trimmed);
        if (!hasNot) {
            sb.append("\n\n**Not: Nasıl yaparsak daha iyi olur?**\n")
              .append("Bu konuyla ilgili belge veya kurallarınızı 'Kaynak & Bellek' sekmesine eklerseniz yanıtlar yerel RAG kaynaklarıyla %100 doğrulanır.");
        }
        if (!hasGelisim) {
            String m = (usedModel != null && !usedModel.isEmpty()) ? usedModel : "model";
            sb.append("\n**Gelişim Notu:** Eksik: ").append(m)
              .append(" çıktısında yapılandırılmış öz-denetim alt bilgisi otomatik tamamlandı | Yeni Kural: Her nihai yanıtta kaynak doğrulaması ve ölçülebilir öz-denetim satırını zorunlu üret.");
        }
        return sb.toString();
    }

    /**
     * Strips the meta footer (`Not:` / `Gelişim Notu:`) before TTS speech so voice output stays crisp.
     */
    public static String stripFooterForVoice(String text) {
        if (text == null) return "";
        int idx = text.indexOf("**Not: Nasıl yaparsak daha iyi olur?");
        if (idx < 0) idx = text.indexOf("Not: Nasıl yaparsak daha iyi olur?");
        if (idx > 0) {
            return text.substring(0, idx).trim();
        }
        return text;
    }
}
