package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.dto.KbSource;
import com.smartcampus.entity.KbChunk;
import com.smartcampus.entity.Notice;
import com.smartcampus.mapper.KbChunkMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 知识库服务(轻量向量检索方案):
 * 文本片段由 Ollama bge-m3 模型向量化后存入 MySQL(kb_chunk 表),
 * 检索时在服务端内存中计算余弦相似度取 topK。
 * 数据源:resources/kb 下的静态教务知识文档 + notice 表动态公告。
 * (选型说明:早期尝试集成 Chroma 向量库,因其原生二进制在本机环境存在兼容
 * 崩溃问题,故采用上述轻量方案,检索效果对中小规模教务知识库等价。)
 */
@Slf4j
@Service
public class KbService {

    private static final int MAX_CHUNK = 400;
    private static final int BATCH_SIZE = 16;
    private static final String INDEX_REVISION = "v2:";
    private static final String UPLOAD_PRIVATE = "upload/";
    private static final String UPLOAD_PUBLIC = "upload-public/";
    /** 相似度阈值:低于该值的片段视为不相关,纯闲聊问题不带知识库上下文 */
    private static final double MIN_SCORE = 0.45;

    private final RestClient ollamaRestClient;
    private final NoticeService noticeService;
    private final KbChunkMapper kbChunkMapper;
    private final TransactionTemplate transactions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${ollama.embedding-model}")
    private String embeddingModel;

    @Value("${ai.top-k:3}")
    private int topK;

    /** 内存缓存(片段 + 向量),只读加载后用于余弦检索 */
    private volatile List<Chunk> chunks = List.of();

    private volatile boolean ready;

    /** 索引构建互斥:同一时刻只允许一个线程全量重建,抢不到的直接降级(不排队) */
    private final AtomicBoolean indexing = new AtomicBoolean(false);
    /** 失败退避截止时间:Ollama 没起时避免每次问答都触发一次全量重建 */
    private volatile long retryAt;
    private static final long RETRY_BACKOFF_MS = 30_000L;

    /**
     * 启动后台预热：重启后内存态丢失，若等到第一次问答再索引，首个请求会明显变慢。
     * 这里只做异步触发，失败由 ensureReady 自己的退避机制处理，不影响启动。
     */
    @jakarta.annotation.PostConstruct
    void warmUp() {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                ensureReady();
            } catch (Exception e) {
                log.warn("知识库启动预热失败（将在首次问答时重试）: {}", e.getMessage());
            }
        });
    }

    public KbService(@Qualifier("ollamaRestClient") RestClient ollamaRestClient,
                     NoticeService noticeService, KbChunkMapper kbChunkMapper,
                     TransactionTemplate transactions) {
        this.ollamaRestClient = ollamaRestClient;
        this.noticeService = noticeService;
        this.kbChunkMapper = kbChunkMapper;
        this.transactions = transactions;
    }

    /** 检索片段实体(含向量) */
    private static class Chunk {
        String id;
        String title;
        String source;
        String text;
        double[] vector;

        Chunk(String id, String title, String source, String text, double[] vector) {
            this.id = id;
            this.title = title;
            this.source = source;
            this.text = text;
            this.vector = vector;
        }
    }

    /**
     * 确保知识库就绪:库表为空则先全量索引,再加载向量进内存。
     * 任何一步失败都只降级(返回 false,由调用方走无知识库兜底),不阻断主流程。
     */
    public boolean ensureReady() {
        if (ready) {
            return true;
        }
        if (System.currentTimeMillis() < retryAt) {
            // 上一轮刚失败过，退避期内直接降级，不重复触发全量重建
            return false;
        }
        if (!indexing.compareAndSet(false, true)) {
            // 已有线程在重建：本请求不排队等待(那会把所有问答卡在重启期间)，直接降级
            return ready;
        }
        try {
            List<KbChunk> rows = kbChunkMapper.selectList(null);
            if (rows.isEmpty() || rows.stream().noneMatch(r -> r.getSource() != null && r.getSource().startsWith(INDEX_REVISION + "kb/"))
                    || rows.stream().anyMatch(r -> r.getSource() == null
                    || !r.getSource().startsWith(INDEX_REVISION))) {
                // 旧索引可能含私有公告或过时制度。整批重建成功前不发布任何旧片段。
                indexAll();
            } else {
                loadAll(rows);
            }
            ready = true;
            retryAt = 0L;
            log.info("知识库就绪:共 {} 个片段", chunks.size());
        } catch (Exception e) {
            retryAt = System.currentTimeMillis() + RETRY_BACKOFF_MS;
            log.warn("知识库初始化失败,{} 秒内降级为无知识库上下文", RETRY_BACKOFF_MS / 1000, e);
        } finally {
            indexing.set(false);
        }
        return ready;
    }

    // ---------- 公告增量索引(新增/修改/删除后同步) ----------

    /**
     * 公告保存后同步索引单条片段。失败只降级：下次 ensureReady 校验 v2 前缀时会走全量重建。
     */
    public synchronized void refreshNotice(Notice notice) {
        if (notice == null || notice.getId() == null) {
            return;
        }
        try {
            if (!ensureReady()) {
                // 索引本轮就不健康，等下次全量重建，不做增量
                return;
            }
            String source = INDEX_REVISION + "notice/" + notice.getId();
            String text = isPublicNotice(notice) ? noticeText(notice) : null;
            boolean keep = text != null && !text.isBlank();
            double[] vector = keep ? embedSingle(text) : null;
            String embeddingJson = keep ? toJsonArray(vector) : null;
            transactions.executeWithoutResult(status -> {
                kbChunkMapper.delete(new LambdaQueryWrapper<KbChunk>()
                        .eq(KbChunk::getSource, source));
                if (keep && embeddingJson != null) {
                    KbChunk entity = new KbChunk();
                    entity.setTitle("教务公告:" + notice.getTitle());
                    entity.setSource(source);
                    entity.setContent(text);
                    entity.setEmbedding(embeddingJson);
                    kbChunkMapper.insert(entity);
                }
            });
            loadAll(kbChunkMapper.selectList(null));
            log.info("公告 {} 索引已更新(收录={})", notice.getId(), keep);
        } catch (Exception e) {
            log.warn("公告 {} 增量索引失败，将在下次全量重建时修正", notice.getId(), e);
        }
    }

    /** 公告删除后从索引移除对应片段 */
    public synchronized void removeNotice(Long noticeId) {
        if (noticeId == null) {
            return;
        }
        try {
            String source = INDEX_REVISION + "notice/" + noticeId;
            transactions.executeWithoutResult(status -> kbChunkMapper.delete(
                    new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getSource, source)));
            if (ready) {
                loadAll(kbChunkMapper.selectList(null));
            }
        } catch (Exception e) {
            log.warn("公告 {} 从索引移除失败，将在下次全量重建时修正", noticeId, e);
        }
    }

    /**
     * 检索与问题最相关的 topK 个片段(余弦相似度);
     * 未就绪或失败时返回空列表(纯闲聊兜底)
     */
    public List<KbSource> search(String query) {
        return search(query, false);
    }

    public List<KbSource> searchPolicies(String query) {
        return search(query, true);
    }

    private List<KbSource> search(String query, boolean policiesOnly) {
        if (!ensureReady()) {
            return List.of();
        }
        try {
            double[] queryVec = embedSingle(query);
            List<Chunk> hit = new ArrayList<>();
            Map<String, Notice> visible = policiesOnly ? Map.of() : publicNotices().stream()
                    .collect(Collectors.toMap(n -> "notice/" + n.getId(), n -> n, (a, b) -> a));
            for (Chunk c : chunks) {
                Notice notice = visible.get(c.source);
                if (c.source.startsWith("kb/") || (!policiesOnly && c.source.startsWith(UPLOAD_PUBLIC)) || (notice != null
                        && c.text.equals(noticeText(notice))
                        && c.title.equals("教务公告:" + notice.getTitle()))) {
                    hit.add(c);
                }
            }
            hit.sort(Comparator.comparingDouble((Chunk c) -> cosine(c.vector, queryVec)).reversed());
            List<KbSource> sources = new ArrayList<>();
            for (int i = 0; i < Math.min(topK, hit.size()); i++) {
                Chunk c = hit.get(i);
                double sim = cosine(c.vector, queryVec);
                if (sim < MIN_SCORE) {
                    break; // 已按相似度降序,后续更低,直接结束
                }
                KbSource s = new KbSource();
                s.setTitle(c.title);
                s.setSource(c.source);
                s.setContent(c.text);
                s.setScore(Math.round(sim * 10000.0) / 10000.0);
                sources.add(s);
            }
            return sources;
        } catch (Exception e) {
            log.warn("知识库检索失败,降级为无上下文回答: {}", e.getMessage());
            return List.of();
        }
    }

    /** 当前知识库状态(只读快照，不触发初始化：低权限轮询不该放大重建/重试) */
    public Map<String, Object> status() {
        Map<String, Object> map = new HashMap<>();
        map.put("ready", ready);
        map.put("storage", "mysql-cosine");
        map.put("count", ready ? chunks.size() : -1);
        return map;
    }

    /** 清空并重建知识库(开发/内容更新时调用) */
    public Map<String, Object> rebuild() {
        if (!indexing.compareAndSet(false, true)) {
            throw new RuntimeException("知识库正在重建中，请稍后再试");
        }
        try {
            indexAll();
            ready = true;
            retryAt = 0L;
        } catch (Exception e) {
            log.error("知识库重建失败", e);
            retryAt = System.currentTimeMillis() + RETRY_BACKOFF_MS;
            throw new RuntimeException("知识库重建失败: " + e.getMessage());
        } finally {
            indexing.set(false);
        }
        return status();
    }

    // ---------- 上传文档增量索引 ----------

    /**
     * 上传文档增量入库：同一来源（文件名）先删旧片段再写新片段，其它来源不受影响。
     *
     * @return fileName / source / chunks（本次写入片段数）/ totalChunks（知识库总片段数）
     */
    public Map<String, Object> ingestDocument(String fileName, String text) {
        return ingestDocument(fileName, text, false);
    }

    /** Explicitly confirmed campus-wide documents can be retrieved locally, never by cloud policy search. */
    public synchronized Map<String, Object> ingestDocument(String fileName, String text, boolean publicForCampus) {
        if (indexing.get()) {
            throw new IllegalStateException("知识库正在初始化或重建，请稍后上传");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("缺少文件名");
        }
        if (fileName.length() > 180 || fileName.contains("/") || fileName.contains("\\"))
            throw new IllegalArgumentException("文件名过长或包含路径，请修改文件名");
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("文件没有可索引的文字内容");
        }
        String stem = fileName.replaceFirst("(?i)\\.(pdf|docx|txt|md|markdown)$", "");
        List<ChunkText> parts = chunkMarkdown(stem, text);
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("文件没有可索引的文字内容");
        }
        List<String> texts = new ArrayList<>(parts.size());
        for (ChunkText ct : parts) {
            texts.add(ct.text);
        }
        List<double[]> vectors;
        try {
            vectors = embedBatches(texts);
        } catch (Exception e) {
            throw new RuntimeException("向量化失败，请确认本地 Ollama 与 bge-m3 模型已启动：" + e.getMessage(), e);
        }
        String source = (publicForCampus ? UPLOAD_PUBLIC : UPLOAD_PRIVATE) + fileName;
        List<KbChunk> rows = new ArrayList<>(parts.size());
        try {
            for (int i = 0; i < parts.size(); i++) {
                ChunkText ct = parts.get(i);
                KbChunk entity = new KbChunk();
                entity.setTitle(ct.title);
                entity.setSource(INDEX_REVISION + source);
                entity.setContent(ct.text);
                entity.setEmbedding(toJsonArray(vectors.get(i)));
                rows.add(entity);
            }
        } catch (Exception e) {
            throw new RuntimeException("向量序列化失败：" + e.getMessage(), e);
        }
        transactions.executeWithoutResult(status -> {
            kbChunkMapper.delete(new LambdaQueryWrapper<KbChunk>()
                    .in(KbChunk::getSource, INDEX_REVISION + UPLOAD_PRIVATE + fileName,
                            INDEX_REVISION + UPLOAD_PUBLIC + fileName, UPLOAD_PRIVATE + fileName));
            rows.forEach(kbChunkMapper::insert);
        });
        // 增量写库后刷新内存检索缓存；其它来源片段原样保留
        loadAll(kbChunkMapper.selectList(null));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fileName", fileName);
        data.put("source", source);
        data.put("chunks", rows.size());
        data.put("publicForCampus", publicForCampus);
        data.put("totalChunks", chunks.size());
        log.info("上传文档增量索引完成: {} -> {} 段", fileName, rows.size());
        return data;
    }

    /** 已索引文档清单：按来源聚合片段数，供管理员知识库页面展示 */
    public List<Map<String, Object>> documents() {
        List<KbChunk> rows = kbChunkMapper.selectList(null);
        Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();
        for (KbChunk row : rows) {
            String src = row.getSource() == null ? "" : row.getSource();
            if (src.startsWith(INDEX_REVISION)) {
                src = src.substring(INDEX_REVISION.length());
            }
            if (src.startsWith("notice/")) {
                continue; // 公告是逐条同步的，不按文档列
            }
            Map<String, Object> item = grouped.computeIfAbsent(src, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("source", k);
                boolean publicUpload = k.startsWith(UPLOAD_PUBLIC);
                boolean uploaded = publicUpload || k.startsWith(UPLOAD_PRIVATE);
                m.put("title", uploaded ? k.substring(k.indexOf('/') + 1) : k);
                m.put("chunks", 0);
                m.put("uploaded", uploaded);
                m.put("publicForCampus", publicUpload);
                m.put("scope", publicUpload ? "校内公开 · 仅本地检索"
                        : uploaded ? "未授权公开 · 不参与检索" : "随附制度");
                return m;
            });
            item.put("chunks", ((Integer) item.get("chunks")) + 1);
        }
        return new ArrayList<>(grouped.values());
    }

    // ---------- 索引构建 ----------

    /** 索引全部数据:resources/kb 静态文档 + notice 表动态公告 */
    private synchronized void indexAll() throws Exception {
        List<Chunk> indexed = new ArrayList<>();
        // 1) 静态教务知识文档
        Resource[] resources = new PathMatchingResourcePatternResolver(KbService.class.getClassLoader())
                .getResources("classpath:kb/*.md");
        List<String> docTexts = new ArrayList<>();
        List<Chunk> docChunks = new ArrayList<>();
        for (Resource r : resources) {
            String filename = r.getFilename();
            String stem = filename != null && filename.endsWith(".md")
                    ? filename.substring(0, filename.length() - 3) : "文档";
            String content = new String(r.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            for (ChunkText ct : chunkMarkdown(stem, content)) {
                docTexts.add(ct.text);
                docChunks.add(new Chunk("kb-" + ct.id, ct.title, ct.source, ct.text, null));
            }
        }
        // 2) notice 表公告,按条一块,内容截断防止超长
        List<Notice> notices = publicNotices();
        List<String> noticeTexts = new ArrayList<>();
        List<Chunk> noticeChunks = new ArrayList<>();
        for (Notice n : notices) {
            String text = noticeText(n);
            if (text == null || text.isBlank()) {
                continue;
            }
            noticeTexts.add(text);
            noticeChunks.add(new Chunk("notice-" + n.getId(), "教务公告:" + n.getTitle(),
                    "notice/" + n.getId(), text, null));
        }
        log.info("开始向量化索引:静态文档 {} 段,公告 {} 条",
                docTexts.size(), noticeTexts.size());
        List<String> allTexts = new ArrayList<>(docTexts);
        allTexts.addAll(noticeTexts);
        List<Chunk> allChunks = new ArrayList<>(docChunks);
        allChunks.addAll(noticeChunks);

        // 3) 上传文件的已提取片段是持久化内容而非可丢弃缓存。
        // 重建同一批向量，保留原可见范围；旧上传不会被静默公开。
        for (KbChunk row : kbChunkMapper.selectList(null)) {
            String source = row.getSource();
            if (source == null) continue;
            String relative = source.startsWith(INDEX_REVISION) ? source.substring(INDEX_REVISION.length())
                    : source.startsWith(UPLOAD_PRIVATE) ? source : "";
            // 非版本化旧资料只可作为未公开内容保留。
            if (!(relative.startsWith(UPLOAD_PRIVATE) || relative.startsWith(UPLOAD_PUBLIC))
                    || row.getContent() == null || row.getContent().isBlank()) continue;
            allTexts.add(row.getContent());
            allChunks.add(new Chunk("upload-" + row.getId(), row.getTitle(), relative, row.getContent(), null));
        }
        List<double[]> vectors = embedBatches(allTexts);
        List<KbChunk> rows = new ArrayList<>();
        for (int i = 0; i < allChunks.size(); i++) {
            Chunk c = allChunks.get(i);
            c.vector = vectors.get(i);
            KbChunk entity = new KbChunk();
            entity.setTitle(c.title);
            entity.setSource(INDEX_REVISION + c.source);
            entity.setContent(c.text);
            entity.setEmbedding(toJsonArray(c.vector));
            rows.add(entity);
            indexed.add(c);
        }
        transactions.executeWithoutResult(status -> {
            kbChunkMapper.delete(null);
            rows.forEach(kbChunkMapper::insert);
        });
        chunks = List.copyOf(indexed);
        log.info("知识库索引完成,共入库 {} 段", indexed.size());
    }

    /** 从 MySQL 加载全部片段与向量到内存 */
    private void loadAll(List<KbChunk> entities) {
        List<Chunk> loaded = new ArrayList<>(entities.size());
        for (KbChunk e : entities) {
            String source = e.getSource() == null ? "" : e.getSource();
            String relative = source.startsWith(INDEX_REVISION)
                    ? source.substring(INDEX_REVISION.length()) : source;
            loaded.add(new Chunk(String.valueOf(e.getId()), e.getTitle(), relative,
                    e.getContent(), parseJsonArray(e.getEmbedding())));
        }
        chunks = List.copyOf(loaded);
        log.info("知识库向量已加载:{} 段", loaded.size());
    }

    private List<Notice> publicNotices() {
        return noticeService.list(new LambdaQueryWrapper<Notice>().and(q -> q
                .isNull(Notice::getTargetType).or().eq(Notice::getTargetType, "")
                .or().eq(Notice::getTargetType, "ALL").or().eq(Notice::getTargetType, "STUDENT")))
                .stream().filter(this::isPublicNotice).toList();
    }

    /**
     * 是否收录进知识库：与 NoticeController 的学生可见口径对齐(ALL/空/STUDENT)。
     * 学生是本系统 AI 问答的主要使用者，只收 ALL 会让定向学生的公告问答查不到。
     */
    private boolean isPublicNotice(Notice n) {
        String target = n.getTargetType();
        return target == null || target.isBlank() || "ALL".equals(target) || "STUDENT".equals(target);
    }

    private String noticeText(Notice notice) {
        String content = notice.getContent();
        return content == null ? null : content.substring(0, Math.min(1500, content.length()));
    }

    /** markdown 分块结果(文本) */
    private static class ChunkText {
        String id;
        String title;
        String source;
        String text;

        ChunkText(String id, String title, String source, String text) {
            this.id = id;
            this.title = title;
            this.source = source;
            this.text = text;
        }
    }

    /** markdown 文档分块:以标题(#/##)分段,超长正文按空行切段 */
    private List<ChunkText> chunkMarkdown(String stem, String content) {
        List<ChunkText> chunks = new ArrayList<>();
        String[] lines = content.split("\\r?\\n");
        String heading = "";
        StringBuilder body = new StringBuilder();
        int seq = 0;
        for (String line : lines) {
            if (line.startsWith("#")) {
                flushSection(chunks, stem, heading, body, ++seq);
                heading = line;
            } else {
                body.append(line).append('\n');
            }
        }
        flushSection(chunks, stem, heading, body, ++seq);
        return chunks;
    }

    private void flushSection(List<ChunkText> chunks, String stem, String heading,
                              StringBuilder body, int seq) {
        if (body.toString().isBlank()) {
            body.setLength(0);
            return;
        }
        String title = heading.isEmpty() ? stem : heading.replaceFirst("^#+\\s*", "").trim();
        String head = heading.isEmpty() ? "# " + stem : heading;
        String text = head + "\n" + body.toString().trim();
        if (text.length() <= MAX_CHUNK) {
            chunks.add(new ChunkText(stem + "-" + seq, title, "kb/" + stem + ".md", text));
        } else {
            String[] paras = body.toString().split("\\n\\s*\\n");
            StringBuilder cur = new StringBuilder(head + "\n");
            int sub = 0;
            for (String p : paras) {
                if (p.isBlank()) {
                    continue;
                }
                if (cur.length() + p.length() > MAX_CHUNK && cur.length() > head.length()) {
                    chunks.add(new ChunkText(stem + "-" + seq + "-" + (++sub),
                            title, "kb/" + stem + ".md", cur.toString().trim()));
                    cur.setLength(0);
                }
                cur.append(p).append('\n');
            }
            if (!cur.toString().isBlank()) {
                chunks.add(new ChunkText(stem + "-" + seq + "-" + (++sub),
                        title, "kb/" + stem + ".md", cur.toString().trim()));
            }
        }
        body.setLength(0);
    }

    // ---------- 向量化与相似度 ----------

    /** 分批调用 bge-m3 嵌入模型 */
    private List<double[]> embedBatches(List<String> texts) throws Exception {
        List<double[]> all = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i += BATCH_SIZE) {
            List<String> batch = texts.subList(i, Math.min(i + BATCH_SIZE, texts.size()));
            all.addAll(embed(batch));
        }
        return all;
    }

    private double[] embedSingle(String text) throws Exception {
        return embed(List.of(text)).get(0);
    }

    /** 调用 Ollama bge-m3 嵌入模型,texts 非空即返回同长度向量 */
    private List<double[]> embed(List<String> texts) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("model", embeddingModel);
        body.put("input", texts);
        String resp = ollamaRestClient.post()
                .uri("/api/embed")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
        JsonNode arr = objectMapper.readTree(resp).path("embeddings");
        if (!arr.isArray() || arr.size() != texts.size())
            throw new IllegalStateException("向量服务返回数量与文本数量不一致");
        List<double[]> result = new ArrayList<>(arr.size());
        for (JsonNode row : arr) {
            if (!row.isArray() || row.isEmpty()) throw new IllegalStateException("向量服务返回空向量");
            double[] v = new double[row.size()];
            for (int j = 0; j < row.size(); j++) {
                if (!row.get(j).isNumber()) throw new IllegalStateException("向量服务返回非数字值");
                v[j] = row.get(j).asDouble();
                if (!Double.isFinite(v[j])) throw new IllegalStateException("向量服务返回非有限数值");
            }
            result.add(v);
        }
        return result;
    }

    /** 余弦相似度 */
    private double cosine(double[] a, double[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0;
        }
        // 不同维度的向量不可比较；需重建索引，而不是截断凑相似度。
        int n = a.length;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < n; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private String toJsonArray(double[] v) throws Exception {
        return objectMapper.writeValueAsString(v);
    }

    private double[] parseJsonArray(String json) {
        try {
            JsonNode arr = objectMapper.readTree(json);
            double[] v = new double[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                v[i] = arr.get(i).asDouble();
            }
            return v;
        } catch (Exception e) {
            log.warn("向量解析失败(id 相关片段被忽略): {}", e.getMessage());
            return new double[0];
        }
    }
}
