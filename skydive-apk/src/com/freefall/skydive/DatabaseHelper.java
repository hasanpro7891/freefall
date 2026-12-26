package com.freefall.skydive;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Production SQLite Data Layer for "17" with schema migrations, indexes, seed data,
 * user-consented memory management (export/delete), RAG document chunks, tool call traces,
 * user feedback learning, eval runs, and PII-masked audit logs.
 */
public class DatabaseHelper extends SQLiteOpenHelper {

    public static final String DB_NAME = "seventeen_ai.db";
    public static final int DB_VERSION = 3;

    private static volatile DatabaseHelper singleton;

    public static synchronized DatabaseHelper getInstance(Context ctx) {
        if (singleton == null && ctx != null) {
            singleton = new DatabaseHelper(ctx.getApplicationContext());
        }
        return singleton;
    }

    private DatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // V1 Core Tables: sessions, messages, memories, rag_documents, rag_chunks
        db.execSQL("CREATE TABLE IF NOT EXISTS sessions ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "session_id INTEGER NOT NULL,"
                + "role TEXT NOT NULL,"
                + "content TEXT NOT NULL,"
                + "rationale TEXT,"
                + "sources_json TEXT,"
                + "model_used TEXT,"
                + "latency_ms INTEGER DEFAULT 0,"
                + "tokens_est INTEGER DEFAULT 0,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_session ON messages(session_id, created_at)");

        db.execSQL("CREATE TABLE IF NOT EXISTS memories ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "category TEXT NOT NULL,"
                + "fact TEXT NOT NULL,"
                + "approved INTEGER DEFAULT 1,"
                + "source TEXT,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_memories_approved ON memories(approved, created_at)");

        db.execSQL("CREATE TABLE IF NOT EXISTS rag_documents ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "source_type TEXT NOT NULL,"
                + "raw_text TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS rag_chunks ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "doc_id INTEGER NOT NULL,"
                + "chunk_index INTEGER NOT NULL,"
                + "chunk_text TEXT NOT NULL,"
                + "embedding_json TEXT,"
                + "FOREIGN KEY(doc_id) REFERENCES rag_documents(id) ON DELETE CASCADE)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_rag_chunks_doc ON rag_chunks(doc_id)");

        // Apply V2 & V3 migrations + seed reference data
        applyMigrationV2(db);
        seedInitialData(db);
        seedSevenSkillRepoDocs(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            applyMigrationV2(db);
        }
        if (oldVersion < 3) {
            seedSevenSkillRepoDocs(db);
        }
    }

    private void applyMigrationV2(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tool_calls ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "session_id INTEGER DEFAULT 0,"
                + "tool_name TEXT NOT NULL,"
                + "args_masked TEXT,"
                + "result_summary TEXT,"
                + "status TEXT NOT NULL,"
                + "duration_ms INTEGER DEFAULT 0,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tool_calls_time ON tool_calls(created_at DESC)");

        db.execSQL("CREATE TABLE IF NOT EXISTS feedback ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "message_id INTEGER DEFAULT 0,"
                + "rating INTEGER NOT NULL," // +1 or -1
                + "note TEXT,"
                + "extracted_rule TEXT,"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS audit_logs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "event_type TEXT NOT NULL,"
                + "severity TEXT NOT NULL,"
                + "detail_masked TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_audit_time ON audit_logs(created_at DESC)");

        db.execSQL("CREATE TABLE IF NOT EXISTS eval_runs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "suite_name TEXT NOT NULL,"
                + "passed_count INTEGER NOT NULL,"
                + "total_count INTEGER NOT NULL,"
                + "avg_latency_ms INTEGER NOT NULL,"
                + "report_text TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL)");
    }

    private void seedInitialData(SQLiteDatabase db) {
        long now = System.currentTimeMillis();
        ContentValues s = new ContentValues();
        s.put("title", "Ana Çalışma Oturumu");
        s.put("created_at", now);
        s.put("updated_at", now);
        db.insert("sessions", null, s);

        insertSeedDocIfAbsent(db, "17 Çekirdek Çalışma ve Doğruluk Protokolü", "system_seed",
                "17 AI-First Sistem Kuralları:\n"
                + "1. Radikal Dürüstlük ve Hap Bilgi: Selamlama ve dolgu cümlesi yasaktır. İlk cümlede doğrudan net sonuç verilir.\n"
                + "2. %99,9 Kesinlik ve Varsayım Etiketi: Doğrulanmamış veya tahmin içeren her ifadenin başına **VARSAYIMIM BU:** etiketi konur.\n"
                + "3. Zorunlu Araştırma: Kullanıcıya 'kendin bak' denmez; güncel kaynak ve tarih belirtilir.\n"
                + "4. Bozuk Ses Onarımı: Yarım veya hatalı STT kelimeleri bağlamdan otomatik onarılır, soru sorup iş durdurulmaz.\n"
                + "5. Görsel Kimlik Koruma (Identity Preservation): Referans yüz görsellerinde göz, burun, çene ve özgün asimetri sabit kısıttır (Feature Locking); yalnız saç, kıyafet, arka plan ve ışık uyarlanır.");

        insertSeedDocIfAbsent(db, "17 Araçlar, Güvenlik ve Finans Hesaplama Kılavuzu", "system_seed",
                "17 Güvenlik ve Araç Mimarisi:\n"
                + "• Finans/Kredi Hesapları: Taksit ve kredi sorularında onay engeli ve toplam faiz maliyeti en başta belirtilir; hesaplamalar math_calculator aracıyla deterministik yapılır.\n"
                + "• Güvenlik Kapısı (Safety Gate): Banka transferi, ödeme tamamlama ve kalıcı veri silme adımlarında otomatik tıklama durdurulup kullanıcıdan açık onay alınır.\n"
                + "• PII Maskeleme: TC Kimlik, IBAN, kredi kartı ve API anahtarları loglara maskelenerek ([MASKED_*]) yazılır.");
    }

    private void seedSevenSkillRepoDocs(SQLiteDatabase db) {
        insertSeedDocIfAbsent(db, "17 Kurulu Yetenek Paketi: RTK, Caveman ve OmniRoute", "skill_pack_seed",
                "17 İçinde Kurulu Token & Yönlendirme Motorları:\n"
                + "• RTK (rtk-ai/rtk — Rust Token Killer): UI ağacı, RAG ve araç çıktılarındaki ANSI kodlarını, boşlukları ve ardışık tekrarları ([xN]) sıkıştırarak girdi token tüketimini %25-%80 azaltır; tasarrufu RTK Gain sayacında izler.\n"
                + "• Caveman (JuliusBrussee/caveman): '/caveman' komutu veya HUD çipiyle açılır. Tören/dolgu cümlelerini siler, önce yanıtı verir, cümleleri <=20 kelime tutar ve çıktı tokenlarını ~%65 azaltır; kod, sayı ve güvenlik uyarılarını tam korur.\n"
                + "• OmniRoute (cheaper-inference/OmniRoute): Tek OpenAI-uyumlu uç noktadan (/v1/models ve /v1/chat/completions, varsayılan port 20128) yüzlerce ücretsiz ve frontier modele kota/hata duyarlı otomatik geçiş sağlar.");

        insertSeedDocIfAbsent(db, "17 Kurulu Yetenek Paketi: Superpowers, Karpathy Skills, Ponytail ve UI/UX Pro Max", "skill_pack_seed",
                "17 İçinde Kurulu Mühendislik ve Tasarım Yetenekleri:\n"
                + "• Superpowers (obra/superpowers): Kodlama/otomasyon öncesi planlama, kanıta dayalı kök-neden hata ayıklama (Systematic Debugging), TDD ve tamamlandı demeden önce doğrulama (Verification-Before-Completion) uygular.\n"
                + "• Karpathy Skills (multica-ai/andrej-karpathy-skills): Think Before Coding (varsayım ve ödünleşimleri açıkla), Simplicity First (spekülatif kod yok), Surgical Changes (yalnızca istenen yere dokun), Goal-Driven Execution.\n"
                + "• Ponytail (DietrichGebert/ponytail): '/ponytail' YAGNI kıdemli geliştirici modu — en iyi kod hiç yazılmayan koddur; mevcut platform yeteneklerini kullanarak en küçük tam çözümü üretir.\n"
                + "• UI/UX Pro Max (nextlevelbuilder/ui-ux-pro-max-skill): 10 öncelikli tasarım sistemi (WCAG >=4.5:1 kontrast, >=48dp dokunma hedefi, CLS <0.1, 4 küratörlü tema paleti: AI-Native Indigo, Daylight Slate, Cyber Emerald, Nordic Studio).");
    }

    private void insertSeedDocIfAbsent(SQLiteDatabase db, String title, String type, String text) {
        try (Cursor c = db.rawQuery("SELECT id FROM rag_documents WHERE title=? LIMIT 1", new String[]{title})) {
            if (c.moveToFirst()) return;
        }
        long now = System.currentTimeMillis();
        ContentValues dv = new ContentValues();
        dv.put("title", title);
        dv.put("source_type", type);
        dv.put("raw_text", text);
        dv.put("created_at", now);
        long docId = db.insert("rag_documents", null, dv);
        if (docId > 0) {
            List<String> chunks = RagEngine.chunkTextStatic(text, 380, 70);
            for (int i = 0; i < chunks.size(); i++) {
                ContentValues cv = new ContentValues();
                cv.put("doc_id", docId);
                cv.put("chunk_index", i);
                cv.put("chunk_text", chunks.get(i));
                db.insert("rag_chunks", null, cv);
            }
        }
    }

    // ==================== SESSIONS & MESSAGES ====================

    public static class MessageRow {
        public long id;
        public String role;
        public String content;
        public String rationale;
        public String sourcesJson;
        public String modelUsed;
        public long latencyMs;
        public int tokensEst;
        public long createdAt;
    }

    public synchronized long getActiveSessionId() {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT id FROM sessions ORDER BY updated_at DESC LIMIT 1", null)) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("title", "Yeni Oturum");
        cv.put("created_at", now);
        cv.put("updated_at", now);
        return db.insert("sessions", null, cv);
    }

    public synchronized long createNewSession(String title) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("title", (title == null || title.isEmpty()) ? "Oturum" : title);
        cv.put("created_at", now);
        cv.put("updated_at", now);
        return db.insert("sessions", null, cv);
    }

    public synchronized long insertMessage(
            long sessionId,
            String role,
            String content,
            String rationale,
            List<String> sources,
            String modelUsed,
            long latencyMs,
            int tokensEst
    ) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        JSONArray srcArr = new JSONArray();
        if (sources != null) {
            for (String s : sources) srcArr.put(s);
        }
        ContentValues cv = new ContentValues();
        cv.put("session_id", sessionId);
        cv.put("role", role);
        cv.put("content", content != null ? content : "");
        cv.put("rationale", rationale != null ? rationale : "");
        cv.put("sources_json", srcArr.toString());
        cv.put("model_used", modelUsed != null ? modelUsed : "");
        cv.put("latency_ms", latencyMs);
        cv.put("tokens_est", tokensEst);
        cv.put("created_at", now);
        long msgId = db.insert("messages", null, cv);

        ContentValues up = new ContentValues();
        up.put("updated_at", now);
        db.update("sessions", up, "id=?", new String[]{String.valueOf(sessionId)});
        return msgId;
    }

    public synchronized List<MessageRow> getRecentMessages(long sessionId, int limit) {
        List<MessageRow> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, role, content, rationale, sources_json, model_used, latency_ms, tokens_est, created_at "
                        + "FROM messages WHERE session_id=? ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(sessionId), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                MessageRow r = new MessageRow();
                r.id = c.getLong(0);
                r.role = c.getString(1);
                r.content = c.getString(2);
                r.rationale = c.getString(3);
                r.sourcesJson = c.getString(4);
                r.modelUsed = c.getString(5);
                r.latencyMs = c.getLong(6);
                r.tokensEst = c.getInt(7);
                r.createdAt = c.getLong(8);
                out.add(0, r);
            }
        }
        return out;
    }

    // ==================== PERSISTENT MEMORY (CONSENT, DELETE, EXPORT) ====================

    public static class MemoryRow {
        public long id;
        public String category;
        public String fact;
        public boolean approved;
        public long createdAt;
    }

    public synchronized long upsertMemory(String category, String fact, boolean approved, String source) {
        if (fact == null || fact.trim().length() < 3) return -1;
        String clean = fact.trim();
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT id FROM memories WHERE LOWER(fact)=LOWER(?) LIMIT 1", new String[]{clean})) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        ContentValues cv = new ContentValues();
        cv.put("category", category != null ? category : "user_pref");
        cv.put("fact", clean);
        cv.put("approved", approved ? 1 : 0);
        cv.put("source", source != null ? source : "auto");
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("memories", null, cv);
    }

    public synchronized List<MemoryRow> listMemories(boolean onlyApproved) {
        List<MemoryRow> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String sql = onlyApproved
                ? "SELECT id, category, fact, approved, created_at FROM memories WHERE approved=1 ORDER BY id DESC LIMIT 60"
                : "SELECT id, category, fact, approved, created_at FROM memories ORDER BY id DESC LIMIT 80";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                MemoryRow m = new MemoryRow();
                m.id = c.getLong(0);
                m.category = c.getString(1);
                m.fact = c.getString(2);
                m.approved = c.getInt(3) == 1;
                m.createdAt = c.getLong(4);
                list.add(m);
            }
        }
        return list;
    }

    public synchronized void deleteMemory(long id) {
        getWritableDatabase().delete("memories", "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized void clearAllMemories() {
        getWritableDatabase().delete("memories", null, null);
    }

    public synchronized String exportMemoriesAndFeedbackJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("app", "17");
            root.put("exported_at", System.currentTimeMillis());
            JSONArray memArr = new JSONArray();
            for (MemoryRow m : listMemories(false)) {
                memArr.put(new JSONObject()
                        .put("id", m.id)
                        .put("category", m.category)
                        .put("fact", m.fact)
                        .put("approved", m.approved));
            }
            root.put("memories", memArr);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    // ==================== FEEDBACK, TOOL CALLS, AUDIT & OBSERVABILITY ====================

    public synchronized void recordFeedback(long messageId, int rating, String note, String extractedRule) {
        ContentValues cv = new ContentValues();
        cv.put("message_id", messageId);
        cv.put("rating", rating);
        cv.put("note", Guardrails.maskPii(note));
        cv.put("extracted_rule", extractedRule != null ? extractedRule : "");
        cv.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("feedback", null, cv);

        if (extractedRule != null && !extractedRule.trim().isEmpty()) {
            upsertMemory("learned_rule", extractedRule.trim(), true, "feedback");
        }
    }

    public synchronized void logToolCall(long sessionId, String toolName, String rawArgs, String resultSummary, String status, long durationMs) {
        ContentValues cv = new ContentValues();
        cv.put("session_id", sessionId);
        cv.put("tool_name", toolName);
        cv.put("args_masked", Guardrails.maskPii(rawArgs));
        cv.put("result_summary", Guardrails.maskPii(resultSummary));
        cv.put("status", status);
        cv.put("duration_ms", durationMs);
        cv.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("tool_calls", null, cv);
    }

    public synchronized void logAudit(String eventType, String severity, String detail) {
        ContentValues cv = new ContentValues();
        cv.put("event_type", eventType);
        cv.put("severity", severity);
        cv.put("detail_masked", Guardrails.maskPii(detail));
        cv.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("audit_logs", null, cv);
    }

    public synchronized void recordEvalRun(String suiteName, int passed, int total, long avgLatencyMs, String report) {
        ContentValues cv = new ContentValues();
        cv.put("suite_name", suiteName);
        cv.put("passed_count", passed);
        cv.put("total_count", total);
        cv.put("avg_latency_ms", avgLatencyMs);
        cv.put("report_text", report);
        cv.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("eval_runs", null, cv);
    }

    public static class ObservabilityStats {
        public int totalMessages;
        public long avgLatencyMs;
        public long totalTokensEst;
        public int totalToolCalls;
        public int positiveFeedback;
        public int negativeFeedback;
        public int ragDocCount;
        public int memoryCount;
        public int guardrailBlocks;
    }

    public synchronized ObservabilityStats getObservabilityStats() {
        ObservabilityStats st = new ObservabilityStats();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT COUNT(*), COALESCE(AVG(latency_ms),0), COALESCE(SUM(tokens_est),0) FROM messages WHERE role='model'", null)) {
            if (c.moveToFirst()) {
                st.totalMessages = c.getInt(0);
                st.avgLatencyMs = Math.round(c.getDouble(1));
                st.totalTokensEst = c.getLong(2);
            }
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM tool_calls", null)) {
            if (c.moveToFirst()) st.totalToolCalls = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT COALESCE(SUM(CASE WHEN rating>0 THEN 1 ELSE 0 END),0), COALESCE(SUM(CASE WHEN rating<0 THEN 1 ELSE 0 END),0) FROM feedback", null)) {
            if (c.moveToFirst()) {
                st.positiveFeedback = c.getInt(0);
                st.negativeFeedback = c.getInt(1);
            }
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM rag_documents", null)) {
            if (c.moveToFirst()) st.ragDocCount = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM memories WHERE approved=1", null)) {
            if (c.moveToFirst()) st.memoryCount = c.getInt(0);
        }
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM audit_logs WHERE severity='WARN' OR severity='BLOCK'", null)) {
            if (c.moveToFirst()) st.guardrailBlocks = c.getInt(0);
        }
        return st;
    }

    public synchronized List<String> getRecentAuditAndToolTraces(int limit) {
        List<String> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT tool_name, status, duration_ms, result_summary FROM tool_calls ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                String summary = c.getString(3);
                if (summary != null && summary.length() > 80) summary = summary.substring(0, 80) + "…";
                out.add("🛠️ " + c.getString(0) + " [" + c.getString(1) + ", " + c.getLong(2) + "ms] -> " + summary);
            }
        }
        try (Cursor c = db.rawQuery(
                "SELECT event_type, severity, detail_masked FROM audit_logs ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) {
                out.add("🛡️ [" + c.getString(1) + "] " + c.getString(0) + ": " + c.getString(2));
            }
        }
        return out;
    }
}
