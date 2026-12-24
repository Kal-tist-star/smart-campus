package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.ClazzService;
import com.smartcampus.web.SecurityWebTestSupport;
import com.smartcampus.web.WebSecurityTestConfig;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ClazzController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.6）：
 * <ul>
 *   <li>类级 @PreAuthorize("hasRole('ADMIN')") 对全部端点生效，含读接口：
 *       学生/教师 → 403/403，管理员 → 200/200；</li>
 *   <li>新增/修改无任何字段校验：空班名也 200/200 入库（固化现状，语义表建议 400）；</li>
 *   <li>删除：班级下还有学生 → 现状 HTTP 200 + body code=500；无学生 → 200/200；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
@WebMvcTest(controllers = ClazzController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class ClazzControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ClazzService clazzService;

    @MockBean
    private StudentMapper studentMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // delete() 里按方法引用构造 LambdaQueryWrapper，MP 3.5.5 解析依赖 TableInfo 缓存
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Clazz.class);
        TableInfoHelper.initTableInfo(assistant, Student.class);
    }

    // ---------- 类级 @PreAuthorize("hasRole('ADMIN')")：读接口同样拦截 ----------

    @Test
    @DisplayName("管理员 GET /api/clazz/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(clazzService.list()).thenReturn(List.of(clazz(10L, "软件工程1班", 3L)));

        mockMvc.perform(get("/api/clazz/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].name").value("软件工程1班"))
                .andExpect(jsonPath("$.data[0].majorId").value(3));
    }

    @Test
    @DisplayName("学生 GET /api/clazz/list → 403, code=403（类级 @PreAuthorize 对读接口同样生效）")
    void list_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/clazz/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(clazzService);
    }

    @Test
    @DisplayName("教师 GET /api/clazz/10 → 403, code=403（类级 @PreAuthorize 仅 ADMIN）")
    void getById_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/clazz/10").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(clazzService);
    }

    // ---------- T-1.1 越权矩阵补格：page/save/update/delete 四端点此前无端点级 403 断言 ----------

    @Test
    @DisplayName("T-1.1 学生 GET /api/clazz/page → 403, code=403（page 此前零断言）")
    void page_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/clazz/page").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 POST /api/clazz → 403, code=403（新增班级仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/clazz")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1班\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 PUT /api/clazz → 403, code=403（修改班级仅 ADMIN）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/clazz")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":10,\"name\":\"1班\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 DELETE /api/clazz/10 → 403, code=403（删除班级仅 ADMIN）")
    void delete_asStudent_returns403() throws Exception {
        mockMvc.perform(delete("/api/clazz/10").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 新增/修改：无任何字段校验（固化现状） ----------

    @Test
    @DisplayName("管理员新增班级（空班名也入库） → 200, code=200（无字段校验，语义偏差已固化）")
    void save_blankName_asAdmin_persistsWithoutValidation() throws Exception {
        mockMvc.perform(post("/api/clazz")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"majorId\":3,\"grade\":\"2026级\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        ArgumentCaptor<Clazz> captor = ArgumentCaptor.forClass(Clazz.class);
        verify(clazzService).save(captor.capture());
        assertEquals("", captor.getValue().getName(), "空班名未被拦截，直接入库（T-0.12 建议补非空校验）");
        assertEquals(3L, captor.getValue().getMajorId());
    }

    @Test
    @DisplayName("管理员修改班级 → 200, code=200（同样无字段校验，透传 updateById）")
    void update_asAdmin_returns200() throws Exception {
        mockMvc.perform(put("/api/clazz")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":10,\"name\":\"软件工程2班\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Clazz> captor = ArgumentCaptor.forClass(Clazz.class);
        verify(clazzService).updateById(captor.capture());
        assertEquals(10L, captor.getValue().getId());
        assertEquals("软件工程2班", captor.getValue().getName());
    }

    // ---------- 删除 DELETE /api/clazz/{id} ----------

    @Test
    @DisplayName("管理员删除班级但班级下还有学生 → HTTP 200, code=500（既有约定：冲突走 200/500）")
    void delete_withStudents_http200WithCode500() throws Exception {
        when(studentMapper.selectCount(any())).thenReturn(5L);

        mockMvc.perform(delete("/api/clazz/10").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("班级下还有学生，不能删除"));

        verify(clazzService, never()).removeById(anyLong());
    }

    @Test
    @DisplayName("管理员删除空班级 → 200, code=200")
    void delete_withoutStudents_returns200() throws Exception {
        when(studentMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/clazz/10").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(clazzService).removeById(10L);
    }

    @Test
    @DisplayName("未带 token GET /api/clazz/list → 401, code=401（entryPoint）")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/clazz/list"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(clazzService, studentMapper);
    }

    // ---------- fixtures ----------

    private static Clazz clazz(Long id, String name, Long majorId) {
        Clazz c = new Clazz();
        c.setId(id);
        c.setName(name);
        c.setMajorId(majorId);
        return c;
    }
}
