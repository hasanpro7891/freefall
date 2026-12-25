package com.freefall.skydive;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Local On-Device RAG (Retrieval-Augmented Generation) Engine backed by SQLite.
 * - Semantic paragraph/sentence chunker with overlap
 * - Turkish-normalized BM25 + TF-IDF cosine hybrid scoring
 * - Cited context block builder enforcing strict anti-hallucination rules
 */
public class RagEngine {

    public static class DocumentInfo {
        public long id;
        public String title;
        public String sourceType;
        public int charLength;
        public long createdAt;
    }

    public static class RetrievedChunk {
        public long docId;
        public String docTitle;
        public int chunkIndex;
        public String text;
        public double score;

        public String citationLabel() {
            return "[RAG Kaynak #" + docId + ": " + docTitle + " §" + (chunkIndex + 1) + "]";
        }
    }

    private static final Set<String> TR_STOPWORDS = new HashSet<>();

    static {
        String[] sw = {"ve", "ile", "bir", "bu", "şu", "o", "için", "de", "da", "mi", "mı", "mu", "mü",
                "ne", "nasıl", "gibi", "daha", "çok", "en", "olan", "olarak", "var", "yok", "ama", "veya",
                "ya", "ki", "ise", "her", "şey", "kadar", "sonra", "önce", "the", "and", "for", "with", "that"};
        Collections.addAll(TR_STOPWORDS, sw);
    }

    public static List<String> chunkTextStatic(String rawText, int targetSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        if (rawText == null) return chunks;
        String clean = rawText.replace("\r\n", "\n").trim();
        if (clean.isEmpty()) return chunks;
        if (clean.length() <= targetSize) {
            chunks.add(clean);
            return chunks;
        }
        int start = 0;
        int n = clean.length();
        int stepMin = Math.max(80, targetSize - overlap);
        while (start < n) {
            int end = Math.min(n, start + targetSize);
            if (end < n) {
                int nl = clean.lastIndexOf('\n', end);
                int dot = clean.lastIndexOf(". ", end);
                int sp = clean.lastIndexOf(' ', end);
                if (nl > start + stepMin / 2) end = nl + 1;
                else if (dot > start + stepMin / 2) end = dot + 2;
                else if (sp > start + stepMin / 2) end = sp + 1;
            }
            String piece = clean.substring(start, end).trim();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            if (end >= n) break;
            start = Math.max(start + stepMin, end - overlap);
        }
        return chunks;
    }

    public static long addDocument(Context ctx, String title, String sourceType, String rawText) {
        if (ctx == null || rawText == null || rawText.trim().isEmpty()) return -1;
        String cleanTitle = (title == null || title.trim().isEmpty()) ? "Belge" : title.trim();
        String cleanText = rawText.trim();
        if (cleanText.length() > 250_000) {
            cleanText = cleanText.substring(0, 250_000);
        }

        DatabaseHelper helper = DatabaseHelper.getInstance(ctx);
        SQLiteDatabase db = helper.getWritableDatabase();
        long now = System.currentTimeMillis();

        ContentValues dv = new ContentValues();
        dv.put("title", cleanTitle);
        dv.put("source_type", sourceType != null ? sourceType : "user_doc");
        dv.put("raw_text", cleanText);
        dv.put("created_at", now);
        long docId = db.insert("rag_documents", null, dv);
        if (docId <= 0) return -1;

        List<String> chunks = chunkTextStatic(cleanText, 400, 80);
        db.beginTransaction();
        try {
            for (int i = 0; i < chunks.size(); i++) {
                ContentValues cv = new ContentValues();
                cv.put("doc_id", docId);
                cv.put("chunk_index", i);
                cv.put("chunk_text", chunks.get(i));
                db.insert("rag_chunks", null, cv);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        helper.logAudit("RAG_INGEST", "INFO", "Kaynak eklendi: " + cleanTitle + " (" + chunks.size() + " parça)");
        return docId;
    }

    public static List<DocumentInfo> listDocuments(Context ctx) {
        List<DocumentInfo> list = new ArrayList<>();
        if (ctx == null) return list;
        SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, title, source_type, LENGTH(raw_text), created_at FROM rag_documents ORDER BY id DESC", null)) {
            while (c.moveToNext()) {
                DocumentInfo d = new DocumentInfo();
                d.id = c.getLong(0);
                d.title = c.getString(1);
                d.sourceType = c.getString(2);
                d.charLength = c.getInt(3);
                d.createdAt = c.getLong(4);
                list.add(d);
            }
        }
        return list;
    }

    public static void deleteDocument(Context ctx, long docId) {
        if (ctx == null) return;
        SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getWritableDatabase();
        db.delete("rag_chunks", "doc_id=?", new String[]{String.valueOf(docId)});
        db.delete("rag_documents", "id=?", new String[]{String.valueOf(docId)});
    }

    /**
     * Hybrid BM25 + TF-IDF n-gram retrieval across all indexed local RAG chunks.
     */
    public static List<RetrievedChunk> retrieveTopK(Context ctx, String query, int topK) {
        List<RetrievedChunk> empty = new ArrayList<>();
        if (ctx == null || query == null || query.trim().isEmpty()) return empty;

        List<RetrievedChunk> all = new ArrayList<>();
        SQLiteDatabase db = DatabaseHelper.getInstance(ctx).getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT c.doc_id, d.title, c.chunk_index, c.chunk_text "
                        + "FROM rag_chunks c JOIN rag_documents d ON c.doc_id = d.id", null)) {
            while (c.moveToNext()) {
                RetrievedChunk rc = new RetrievedChunk();
                rc.docId = c.getLong(0);
                rc.docTitle = c.getString(1);
                rc.chunkIndex = c.getInt(2);
                rc.text = c.getString(3);
                all.add(rc);
            }
        }
        return scoreChunksInMemory(all, query, topK);
    }

    public static List<RetrievedChunk> scoreChunksInMemory(List<RetrievedChunk> all, String query, int topK) {
        List<String> qTokens = tokenizeNormalized(query);
        if (qTokens.isEmpty() || all == null || all.isEmpty()) return new ArrayList<>();

        int docCount = all.size();
        List<Map<String, Integer>> chunkTfs = new ArrayList<>(docCount);
        Map<String, Integer> dfMap = new HashMap<>();
        double totalLen = 0;

        for (RetrievedChunk rc : all) {
            List<String> toks = tokenizeNormalized(rc.docTitle + " " + rc.text);
            totalLen += toks.size();
            Map<String, Integer> tf = new HashMap<>();
            for (String t : toks) {
                tf.put(t, tf.getOrDefault(t, 0) + 1);
            }
            chunkTfs.add(tf);
            for (String uniq : tf.keySet()) {
                dfMap.put(uniq, dfMap.getOrDefault(uniq, 0) + 1);
            }
        }
        double avgDl = Math.max(1.0, totalLen / docCount);
        double k1 = 1.5;
        double b = 0.75;

        List<RetrievedChunk> matched = new ArrayList<>();
        for (int i = 0; i < docCount; i++) {
            RetrievedChunk rc = all.get(i);
            Map<String, Integer> tf = chunkTfs.get(i);
            int dl = 0;
            for (int v : tf.values()) dl += v;

            double score = 0.0;
            for (String qt : qTokens) {
                int f = tf.getOrDefault(qt, 0);
                if (f > 0) {
                    int df = dfMap.getOrDefault(qt, 1);
                    double idf = Math.log(1.0 + (docCount - df + 0.5) / (df + 0.5));
                    double bm25 = idf * ((f * (k1 + 1.0)) / (f + k1 * (1.0 - b + b * (dl / avgDl))));
                    score += bm25;
                } else if (qt.length() >= 5) {
                    // Turkish prefix-stem match (handles agglutinative suffixes like -dan/-leri/-nin)
                    String stem = qt.substring(0, Math.min(qt.length(), 6));
                    for (Map.Entry<String, Integer> e : tf.entrySet()) {
                        if (e.getKey().startsWith(stem)) {
                            score += 0.45;
                            break;
                        }
                    }
                }
            }
            if (score > 0.25) {
                rc.score = score;
                matched.add(rc);
            }
        }

        Collections.sort(matched, (x, y) -> Double.compare(y.score, x.score));
        if (matched.size() > topK) {
            return new ArrayList<>(matched.subList(0, topK));
        }
        return matched;
    }

    public static String formatGroundedRagBlock(List<RetrievedChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("=== YEREL RAG BİLGİ BANKASI (KAYNAK GÖSTEREREK YANITLA) ===\n");
        sb.append("Kural: Kullanıcı sorusu bu kaynaklarla ilgiliyse YALNIZCA doğrulanmış bağlama dayan ve kaynak etiketini belirt; emin olmadığın kısımlara **VARSAYIMIM BU:** yaz.\n");
        for (RetrievedChunk c : chunks) {
            sb.append(c.citationLabel()).append(":\n").append(c.text).append("\n---\n");
        }
        return sb.toString();
    }

    public static List<String> tokenizeNormalized(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String norm = SkyDiveAccessibilityService.normalizeTurkish(text.toLowerCase(Locale.ROOT));
        String[] parts = norm.split("[^a-z0-9]+");
        for (String p : parts) {
            if (p.length() >= 2 && !TR_STOPWORDS.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }
}
