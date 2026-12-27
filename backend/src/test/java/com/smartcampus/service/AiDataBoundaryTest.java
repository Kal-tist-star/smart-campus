package com.smartcampus.service;

import com.smartcampus.ai.ChatResult;
import com.smartcampus.ai.LlmClient;
import com.smartcampus.dto.ChatMessage;
import com.smartcampus.dto.KbSource;
import com.smartcampus.entity.AiConversation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

import static org.mockito.Mockito.*;

/**
 * 数据边界：制度类提问可以走云端，但个人数据(历史消息/身份)一律不出本机；
 * 云端不可用(没配 Key)时自动全量回落本地。
 */
class AiDataBoundaryTest {
    private final KbService kb = mock(KbService.class);
    private final AiConversationService history = mock(AiConversationService.class);
    private final LlmClient local = mock(LlmClient.class);
    private final LlmClient cloud = mock(LlmClient.class);
    private final AiToolService tools = mock(AiToolService.class);
    private final AiChatService service = new AiChatService(kb, tools,
            mock(AiChatLogService.class), history, List.of(local, cloud));

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "provider", "deepseek");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student-42", null, List.of()));
        AiConversation conversation = new AiConversation();
        conversation.setId(5L);
        when(history.resolveOrCreate(any(), eq("student-42"), anyString())).thenReturn(conversation);
        when(cloud.name()).thenReturn("deepseek");
        when(local.name()).thenReturn("ollama");
        // Mockito 对接口 default 方法默认返回 false，必须显式打桩
        lenient().when(cloud.isConfigured()).thenReturn(true);
        when(local.chatWithTools(anyList(), anyList())).thenReturn(new ChatResult("本地回答", List.of()));
        when(cloud.chatWithTools(anyList(), anyList())).thenReturn(new ChatResult("公共制度", List.of()));
        KbSource policy = new KbSource();
        policy.setTitle("演示制度");
        policy.setSource("kb/示例.md");
        policy.setContent("已核实示例制度");
        lenient().when(kb.searchPolicies(anyString())).thenReturn(List.of(policy));
        lenient().when(kb.search(anyString())).thenReturn(List.of(policy));
    }

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void policyQuestionGoesCloudWithNoPersonalHistory() {
        // 历史里两条都带个人数据 → 整条剔除，云端只拿到 system + 当前问题
        when(history.loadHistory(5L, "student-42", 10)).thenReturn(List.of(
                new ChatMessage("user", "我的绩点是3.8"),
                new ChatMessage("assistant", "我选了离散数学")));
        service.chat("退课需要什么条件？", null);
        verify(kb).searchPolicies("退课需要什么条件？");
        verify(cloud).chatWithTools(argThat(messages -> messages.size() == 2
                        && messages.stream().noneMatch(m -> m.getContent().contains("3.8")
                        || m.getContent().contains("student-42")
                        || m.getContent().contains("离散数学"))),
                eq(List.of()));
    }

    @Test
    void personalQuestionsStayLocalInBothTransports() {
        when(history.loadHistory(5L, "student-42", 10)).thenReturn(List.of(new ChatMessage("user", "个人历史消息")));
        service.chat("我的离散数学成绩公布了吗", 5L);
        service.chatWithFunction("帮我查离散数学成绩", null);
        service.streamChat("帮我退掉离散数学", 5L, "student-42", mock(SseEmitter.class));
        verify(local, atLeast(2)).chatWithTools(anyList(), anyList());
        verify(local).chatStream(anyList(), any(), any(), any());
        verify(cloud, never()).chatWithTools(anyList(), anyList());
        verify(cloud, never()).chatStream(anyList(), any(), any(), any());
    }

    @Test
    void arbitraryTextStaysLocal() {
        when(history.loadHistory(5L, "student-42", 10)).thenReturn(List.of());
        service.chat("午饭吃什么好呢", null);
        verify(cloud, never()).chatWithTools(anyList(), anyList());
        verify(local).chatWithTools(anyList(), anyList());
    }

    @Test
    void academicFactsUseSameAnswerAndCardAcrossTransports() {
        var card = java.util.Map.<String, Object>of("cardType", "page_preview", "summary", "本人已选 4 门");
        when(tools.academicCard(eq("student-42"), any())).thenReturn(card);
        String q = "我这学期选了几门课？";
        var plain = service.chat(q, 5L);
        var action = service.chatWithFunction(q, 5L);
        service.streamChat(q, 5L, "student-42", mock(SseEmitter.class));
        org.junit.jupiter.api.Assertions.assertEquals(card.get("summary"), plain.getAnswer());
        org.junit.jupiter.api.Assertions.assertEquals(plain, action);
        verify(history, times(3)).saveAssistantMessage(5L, plain.getAnswer(), List.of(), List.of(card));
        verifyNoInteractions(kb);
        verify(cloud, never()).chatStream(anyList(), any(), any(), any());
        verify(cloud, never()).chatWithTools(anyList(), anyList());
        verify(local, never()).chatWithTools(anyList(), anyList());
    }

    @Test
    void missingApiKeyFallsBackToLocalEvenForPolicyQuestions() {
        when(cloud.isConfigured()).thenReturn(false);
        when(history.loadHistory(5L, "student-42", 10)).thenReturn(List.of());
        service.chat("绩点如何计算？", null);
        // 用本地知识库检索，而不是云端
        verify(kb).search("绩点如何计算？");
        verify(cloud, never()).chatWithTools(anyList(), anyList());
        verify(local).chatWithTools(anyList(), anyList());
    }

    @Test
    void unifiedFallbackAndGreetingNeverSendSensitiveText() {
        when(local.isConfigured()).thenReturn(true);
        when(local.chatWithTools(anyList(),anyList())).thenThrow(new RuntimeException("offline"));
        org.junit.jupiter.api.Assertions.assertTrue(service.unifiedChat("二班林宁 123456",null).getAnswer().contains("暂时无法生成"));
        org.junit.jupiter.api.Assertions.assertTrue(service.unifiedChat("你好，二班林宁电话 123456",null).getAnswer().contains("暂时无法生成"));
        verify(cloud,never()).chatWithTools(anyList(),anyList());
    }

    @Test
    void publicQuestionDoesNotEvenLoadHistory() {
        service.unifiedChat("退课需要什么条件？",5L);
        verify(history,never()).loadHistory(any(),any(),anyInt());
        verify(cloud).chatWithTools(anyList(),eq(List.of()));
    }

    @Test
    void policyKeywordsAreNotPermission() {
        service.unifiedChat("请假政策适用于二班同学的诊断书吗",null);
        verify(cloud,never()).chatWithTools(anyList(),anyList());
    }
    @Test
    void noPolicyEvidenceNeverInvokesModel() {
        when(kb.searchPolicies("退课需要什么条件？")).thenReturn(List.of());
        var response = service.unifiedChat("退课需要什么条件？", null);
        org.junit.jupiter.api.Assertions.assertTrue(response.getAnswer().contains("不能替学校确认规定"));
        verify(cloud, never()).chatWithTools(anyList(), anyList());
        verify(local, never()).chatWithTools(anyList(), anyList());
        verify(history).saveAssistantMessage(5L, response.getAnswer(), List.of(), List.of());
    }

    @Test
    void naturalGpaQuestionAnswersFromAuthenticatedRecordsWithoutModel() {
        var card = java.util.Map.<String, Object>of("cardType", "page_preview", "summary", "本学期 GPA 3.70");
        when(tools.academicCard(eq("student-42"), any())).thenReturn(card);
        var response = service.unifiedChat("我现在想知道本学期绩点是多少，有什么提升建议？", null);
        org.junit.jupiter.api.Assertions.assertTrue(response.getAnswer().contains("GPA 3.70"));
        org.junit.jupiter.api.Assertions.assertTrue(response.getAnswer().contains("复习计划"));
        verifyNoInteractions(kb);
        verify(local, never()).chatWithTools(anyList(), anyList());
        verify(cloud, never()).chatWithTools(anyList(), anyList());
    }
}
