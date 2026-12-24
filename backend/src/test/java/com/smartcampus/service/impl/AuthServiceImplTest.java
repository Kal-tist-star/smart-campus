package com.smartcampus.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AuthServiceImpl 纯单元测试:数据库交互全部 mock,不依赖 Spring 上下文与 MySQL。
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    private static final String RAW_PASSWORD = "pw@123456";
    private static final String STORED_HASH = "$2a$10$stored-bcrypt-hash-value";

    @Mock
    private UserMapper userMapper;

    @Mock
    private JwtUtil jwtUtil;

    @Mock
    private PasswordEncoder passwordEncoder;

    private AuthServiceImpl authService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // login() 内部构造 LambdaQueryWrapper<User>().eq(User::getUsername, ...),
        // MyBatis-Plus 3.5.5 解析方法引用列名时依赖 TableInfo 缓存,
        // 纯单测环境没有 MP 启动流程,需手动注册实体元数据(不触库)。
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(userMapper, jwtUtil, passwordEncoder);
    }

    private User activeUser() {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setPassword(STORED_HASH);
        user.setRole("TEACHER");
        user.setStatus(1);
        return user;
    }

    @Test
    void login_success_returnsTokenGeneratedWithUserIdUsernameRole() {
        when(userMapper.selectOne(any())).thenReturn(activeUser());
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_HASH)).thenReturn(true);
        when(jwtUtil.generateToken(7L, "alice", "TEACHER")).thenReturn("jwt-token-abc");

        String token = authService.login("alice", RAW_PASSWORD);

        assertEquals("jwt-token-abc", token);
        verify(jwtUtil).generateToken(7L, "alice", "TEACHER");
        verify(passwordEncoder).matches(RAW_PASSWORD, STORED_HASH);
    }

    @Test
    void login_success_whenStatusIsNull() {
        // 现有实现:status 为 null 时不禁用,允许登录
        User user = activeUser();
        user.setStatus(null);
        when(userMapper.selectOne(any())).thenReturn(user);
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_HASH)).thenReturn(true);
        when(jwtUtil.generateToken(7L, "alice", "TEACHER")).thenReturn("jwt-token-abc");

        assertEquals("jwt-token-abc", authService.login("alice", RAW_PASSWORD));
    }

    @Test
    void login_wrongPassword_rejectedWithGenericMessage() {
        when(userMapper.selectOne(any())).thenReturn(activeUser());
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_HASH)).thenReturn(false);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> authService.login("alice", RAW_PASSWORD));

        assertEquals("用户名或密码错误", ex.getMessage());
        verify(jwtUtil, never()).generateToken(any(), any(), any());
    }

    @Test
    void login_unknownUser_rejectedWithoutPasswordCheck() {
        when(userMapper.selectOne(any())).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> authService.login("ghost", RAW_PASSWORD));

        assertEquals("用户名或密码错误", ex.getMessage());
        verifyNoInteractions(passwordEncoder, jwtUtil);
    }

    @Test
    void login_disabledAccount_rejectedAfterPasswordMatches() {
        User user = activeUser();
        user.setStatus(0);
        when(userMapper.selectOne(any())).thenReturn(user);
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_HASH)).thenReturn(true);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> authService.login("alice", RAW_PASSWORD));

        assertEquals("账号已被禁用", ex.getMessage());
        verify(jwtUtil, never()).generateToken(any(), any(), any());
    }
}
