package com.smartcampus.service;

import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.NotFoundException;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.mapper.AiConversationMapper;
import com.smartcampus.mapper.AiMessageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AiConversationService.requireOwned 直测（T-0.16 直测，2026-11-17）。
 *
 * <p>requireOwned 是私有守护方法，这里不走 Web 层，直接 new AiConversationService
 * （Mapper 全部 Mockito mock，不连库），经以 requireOwned 为第一条语句的公共入口
 * messages() 直调触发。钉死三种形态的异常类型与关键消息：
 * <ul>
 *   <li>会话存在但归属他人 → ForbiddenException（403，身份合法但不是资源属主）</li>
 *   <li>会话不存在 / 已软删除 → NotFoundException（404，不泄露 id 曾存在）</li>
 * </ul>
 */
class AiConversationServiceGuardDirectTest {

    private AiConversationMapper conversationMapper;
    private AiMessageMapper messageMapper;

    private AiConversationService service;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(AiConversationMapper.class);
        messageMapper = mock(AiMessageMapper.class);
        service = new AiConversationService(conversationMapper, messageMapper);
    }

    @Test
    @DisplayName("T-0.16 直测：requireOwned 他人会话 → ForbiddenException「无权访问他人会话」")
    void requireOwned_otherUserConversation_throwsForbiddenException() {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "s001", 0));

        // s002 访问 s001 的会话
        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.messages(5L, "s002"));

        assertEquals("无权访问他人会话", ex.getMessage());
        // 守护短路：绝不读取消息列表
        verifyNoInteractions(messageMapper);
    }

    @Test
    @DisplayName("T-0.16 直测：requireOwned 会话不存在 → NotFoundException「会话不存在」")
    void requireOwned_missingConversation_throwsNotFoundException() {
        when(conversationMapper.selectById(404L)).thenReturn(null);

        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> service.messages(404L, "s001"));

        assertEquals("会话不存在", ex.getMessage());
        verifyNoInteractions(messageMapper);
    }

    @Test
    @DisplayName("T-0.16 直测：requireOwned 已软删除会话 → NotFoundException「会话不存在」")
    void requireOwned_softDeletedConversation_throwsNotFoundException() {
        // 软删除对调用方等同不存在（避免泄露 id 曾存在），必须与「无权」区分开
        when(conversationMapper.selectById(6L)).thenReturn(conversation(6L, "s001", 1));

        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> service.messages(6L, "s001"));

        assertEquals("会话不存在", ex.getMessage());
        verifyNoInteractions(messageMapper);
    }

    // ---------- fixtures ----------

    private static AiConversation conversation(Long id, String username, Integer deleted) {
        AiConversation c = new AiConversation();
        c.setId(id);
        c.setUsername(username);
        c.setDeleted(deleted);
        return c;
    }
}
