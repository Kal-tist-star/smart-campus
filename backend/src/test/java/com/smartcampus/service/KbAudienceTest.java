package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.entity.KbChunk;
import com.smartcampus.entity.Notice;
import com.smartcampus.mapper.KbChunkMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class KbAudienceTest {
    private KbChunk chunk(String source, String title, String content) {
        KbChunk row = new KbChunk();
        row.setId(1L);
        row.setSource(source);
        row.setTitle(title);
        row.setContent(content);
        row.setEmbedding("[1,0]");
        return row;
    }

    @Test
    void noticeMustStillBePublicAndUnchangedAtQueryTime() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Notice.class);
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer http = MockRestServiceServer.bindTo(builder).build();
        for (int i = 0; i < 4; i++) {
            http.expect(requestTo("http://localhost/api/embed"))
                    .andRespond(withSuccess("{\"embeddings\":[[1,0]]}", MediaType.APPLICATION_JSON));
        }
        NoticeService notices = mock(NoticeService.class);
        KbChunkMapper rows = mock(KbChunkMapper.class);
        KbService kb = new KbService(builder.build(), notices, rows, mock(TransactionTemplate.class));
        ReflectionTestUtils.setField(kb, "topK", 3);
        when(rows.selectList(null)).thenReturn(List.of(chunk("v2:notice/7", "教务公告:通知", "原文"),
                chunk("v2:kb/选课管理.md", "制度", "静态段落")));
        Notice n = new Notice();
        n.setId(7L);
        n.setTitle("通知");
        n.setContent("原文");
        n.setTargetType("ALL");
        when(notices.list(org.mockito.ArgumentMatchers.<Wrapper<Notice>>any())).thenReturn(List.of(n));
        assertEquals(2, kb.search("查询").size());
        assertEquals("kb/选课管理.md", kb.searchPolicies("查询").get(0).getSource());
        n.setTargetType("TEACHER");
        assertEquals(1, kb.search("查询").size());
        n.setTargetType("ALL");
        n.setContent("修改后的正文");
        assertEquals(1, kb.search("查询").size());
        http.verify();
    }

    @Test
    void legacyIndexNeverBecomesSearchableIfRebuildFails() {
        KbChunkMapper rows = mock(KbChunkMapper.class);
        when(rows.selectList(null)).thenReturn(List.of(chunk("notice", "教师公告", "仅教师可见")));
        KbService kb = new KbService(mock(RestClient.class), mock(NoticeService.class), rows,
                mock(TransactionTemplate.class));
        assertFalse(kb.ensureReady());
        assertTrue(kb.search("公告").isEmpty());
        verify(rows, never()).delete(any());
    }

    @Test
    void studentNoticeIsSearchableButTeacherNoticeIsNot() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Notice.class);
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer http = MockRestServiceServer.bindTo(builder).build();
        http.expect(requestTo("http://localhost/api/embed"))
                .andRespond(withSuccess("{\"embeddings\":[[1,0]]}", MediaType.APPLICATION_JSON));
        NoticeService notices = mock(NoticeService.class);
        KbChunkMapper rows = mock(KbChunkMapper.class);
        KbService kb = new KbService(builder.build(), notices, rows, mock(TransactionTemplate.class));
        ReflectionTestUtils.setField(kb, "topK", 3);
        when(rows.selectList(null)).thenReturn(List.of(
                chunk("v2:notice/5", "教务公告:学生通知", "只给学生"),
                chunk("v2:kb/通知.md", "制度", "静态段落")));
        Notice n = new Notice();
        n.setId(5L);
        n.setTitle("学生通知");
        n.setContent("只给学生");
        n.setTargetType("STUDENT");
        when(notices.list(org.mockito.ArgumentMatchers.<Wrapper<Notice>>any())).thenReturn(List.of(n));
        // 学生定向公告要能被检索到（与 NoticeController 的学生可见口径对齐）
        assertEquals(2, kb.search("通知").size());
        http.verify();
    }

    @Test
    void statusIsReadOnlyAndNeverTriggersRebuild() {
        KbChunkMapper rows = mock(KbChunkMapper.class);
        KbService kb = new KbService(mock(RestClient.class), mock(NoticeService.class), rows,
                mock(TransactionTemplate.class));
        assertEquals(Boolean.FALSE, kb.status().get("ready"));
        // 低权限轮询 /kb/status 不得触发初始化（否则等于放大重建重试）
        verifyNoInteractions(rows);
    }
    @Test
    void campusApprovedUploadsAreLocalOnlyAndLegacyRemainsPrivate() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer http = MockRestServiceServer.bindTo(builder).build();
        for (int i = 0; i < 2; i++) {
            http.expect(requestTo("http://localhost/api/embed"))
                    .andRespond(withSuccess("{\"embeddings\":[[1,0]]}", MediaType.APPLICATION_JSON));
        }
        NoticeService notices = mock(NoticeService.class);
        KbChunkMapper rows = mock(KbChunkMapper.class);
        KbService kb = new KbService(builder.build(), notices, rows, mock(TransactionTemplate.class));
        ReflectionTestUtils.setField(kb, "topK", 5);
        when(rows.selectList(null)).thenReturn(List.of(
                chunk("v2:upload-public/公开制度.md", "公开文档", "公开本文"),
                chunk("v2:upload/旧材料.md", "待核实材料", "私有正文"),
                chunk("v2:kb/学分.md", "随附制度", "静态段落")));
        when(notices.list(org.mockito.ArgumentMatchers.<Wrapper<Notice>>any())).thenReturn(List.of());
        assertEquals(2, kb.search("查询").size());
        assertTrue(kb.searchPolicies("查询").stream().allMatch(x -> x.getSource().startsWith("kb/")));
        http.verify();
    }

    @Test
    void differentEmbeddingDimensionsDoNotProduceFalseMatches() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer http = MockRestServiceServer.bindTo(builder).build();
        http.expect(requestTo("http://localhost/api/embed"))
                .andRespond(withSuccess("{\"embeddings\":[[1,0,0]]}", MediaType.APPLICATION_JSON));
        NoticeService notices = mock(NoticeService.class);
        KbChunkMapper rows = mock(KbChunkMapper.class);
        KbService kb = new KbService(builder.build(), notices, rows, mock(TransactionTemplate.class));
        ReflectionTestUtils.setField(kb, "topK", 3);
        when(rows.selectList(null)).thenReturn(List.of(chunk("v2:kb/学分.md", "制度", "旧维度")));
        when(notices.list(org.mockito.ArgumentMatchers.<Wrapper<Notice>>any())).thenReturn(List.of());
        assertTrue(kb.search("查询").isEmpty());
        http.verify();
    }
    @Test
    void rebuildReembedsPersistedUploadsAndPreservesVisibility() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost");
        MockRestServiceServer http = MockRestServiceServer.bindTo(builder).build();
        http.expect(org.springframework.test.web.client.ExpectedCount.manyTimes(),
                requestTo("http://localhost/api/embed")).andRespond(request -> {
            String json = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString();
            int n = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).path("input").size();
            String result = "{\"embeddings\":[" + String.join(",", java.util.Collections.nCopies(n, "[1,0]")) + "]}";
            return withSuccess(result, MediaType.APPLICATION_JSON).createResponse(request);
        });
        NoticeService notices = mock(NoticeService.class);
        KbChunkMapper mapper = mock(KbChunkMapper.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        doAnswer(inv -> {
            java.util.function.Consumer<org.springframework.transaction.TransactionStatus> job = inv.getArgument(0);
            job.accept(mock(org.springframework.transaction.TransactionStatus.class));
            return null;
        }).when(tx).executeWithoutResult(any());
        when(mapper.selectList(null)).thenReturn(List.of(
                chunk("v2:upload-public/公开.md", "公开文档", "自定义制度"),
                chunk("v2:upload/旧材料.md", "旧材料", "待确认正文")));
        when(notices.list(org.mockito.ArgumentMatchers.<Wrapper<Notice>>any())).thenReturn(List.of());
        KbService kb = new KbService(builder.build(), notices, mapper, tx);
        ReflectionTestUtils.setField(kb, "topK", 1000);
        ReflectionTestUtils.setField(kb, "embeddingModel", "test");
        assertEquals(true, kb.rebuild().get("ready"));
        var inserted = org.mockito.ArgumentCaptor.forClass(KbChunk.class);
        verify(mapper, atLeast(2)).insert(inserted.capture());
        assertTrue(inserted.getAllValues().stream().anyMatch(x -> x.getSource().equals("v2:upload-public/公开.md") && x.getContent().equals("自定义制度")));
        assertTrue(inserted.getAllValues().stream().anyMatch(x -> x.getSource().equals("v2:upload/旧材料.md") && x.getContent().equals("待确认正文")));
        http.verify();
    }
}
