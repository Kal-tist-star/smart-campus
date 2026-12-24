package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Major;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.MajorService;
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
 * MajorController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.8）：
 * <ul>
 *   <li>类级 @PreAuthorize("hasRole('ADMIN')") 对全部端点生效，含读接口：
 *       学生/教师 → 403/403，管理员 → 200/200；</li>
 *   <li>新增/修改无字段校验，透传服务层；</li>
 *   <li>删除：专业下还有班级 → 现状 HTTP 200 + body code=500；干净专业 → 200/200；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
@WebMvcTest(controllers = MajorController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class MajorControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private MajorService majorService;

    @MockBean
    private ClazzMapper clazzMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // delete() 里按方法引用构造 LambdaQueryWrapper，MP 3.5.5 解析依赖 TableInfo 缓存
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Major.class);
        TableInfoHelper.initTableInfo(assistant, Clazz.class);
    }

    // ---------- 类级 @PreAuthorize("hasRole('ADMIN')")：读接口同样拦截 ----------

    @Test
    @DisplayName("管理员 GET /api/major/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(majorService.list()).thenReturn(List.of(major(3L, "软件工程", 1L)));

        mockMvc.perform(get("/api/major/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].name").value("软件工程"))
                .andExpect(jsonPath("$.data[0].departmentId").value(1));
    }

    @Test
    @DisplayName("学生 GET /api/major/list → 403, code=403（类级 @PreAuthorize 对读接口同样生效）")
    void list_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/major/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(majorService);
    }

    @Test
    @DisplayName("教师 GET /api/major/3 → 403, code=403（类级 @PreAuthorize 仅 ADMIN）")
    void getById_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/major/3").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(majorService);
    }

    // ---------- T-1.1 越权矩阵补格：page/save/update/delete 四端点此前无端点级 403 断言 ----------

    @Test
    @DisplayName("T-1.1 学生 GET /api/major/page → 403, code=403（page 此前零断言）")
    void page_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/major/page").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 POST /api/major → 403, code=403（新增专业仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/major")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"计算机科学\",\"departmentId\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 PUT /api/major → 403, code=403（修改专业仅 ADMIN）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/major")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":3,\"name\":\"计算机科学\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 DELETE /api/major/3 → 403, code=403（删除专业仅 ADMIN）")
    void delete_asStudent_returns403() throws Exception {
        mockMvc.perform(delete("/api/major/3").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 新增/修改：无字段校验，透传服务层 ----------

    @Test
    @DisplayName("管理员新增专业 → 200, code=200（透传 save，无字段校验）")
    void save_asAdmin_returns200() throws Exception {
        mockMvc.perform(post("/api/major")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"软件工程\",\"departmentId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        ArgumentCaptor<Major> captor = ArgumentCaptor.forClass(Major.class);
        verify(majorService).save(captor.capture());
        assertEquals("软件工程", captor.getValue().getName());
        assertEquals(1L, captor.getValue().getDepartmentId());
    }

    @Test
    @DisplayName("管理员修改专业 → 200, code=200（透传 updateById，无字段校验）")
    void update_asAdmin_returns200() throws Exception {
        mockMvc.perform(put("/api/major")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":3,\"name\":\"人工智能\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Major> captor = ArgumentCaptor.forClass(Major.class);
        verify(majorService).updateById(captor.capture());
        assertEquals(3L, captor.getValue().getId());
        assertEquals("人工智能", captor.getValue().getName());
    }

    // ---------- 删除 DELETE /api/major/{id} ----------

    @Test
    @DisplayName("管理员删除专业但专业下还有班级 → HTTP 200, code=500（既有约定：冲突走 200/500）")
    void delete_withClasses_http200WithCode500() throws Exception {
        when(clazzMapper.selectCount(any())).thenReturn(4L);

        mockMvc.perform(delete("/api/major/3").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("专业下还有班级，不能删除"));

        verify(majorService, never()).removeById(anyLong());
    }

    @Test
    @DisplayName("管理员删除干净专业（无班级） → 200, code=200")
    void delete_cleanMajor_returns200() throws Exception {
        when(clazzMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/major/3").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(majorService).removeById(3L);
    }

    @Test
    @DisplayName("未带 token GET /api/major/list → 401, code=401（entryPoint）")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/major/list"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(majorService, clazzMapper);
    }

    // ---------- fixtures ----------

    private static Major major(Long id, String name, Long departmentId) {
        Major m = new Major();
        m.setId(id);
        m.setName(name);
        m.setDepartmentId(departmentId);
        return m;
    }
}
