package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Department;
import com.smartcampus.entity.Major;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.MajorMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.DepartmentService;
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
 * DepartmentController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.7）：
 * <ul>
 *   <li>类级 @PreAuthorize("hasRole('ADMIN')") 对全部端点生效，含读接口：
 *       学生/教师 → 403/403，管理员 → 200/200；</li>
 *   <li>新增/修改无字段校验，透传服务层；</li>
 *   <li>删除：院系下还有专业或教师 → 现状 HTTP 200 + body code=500（两个冲突分支都覆盖）；
 *       干净院系 → 200/200；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
@WebMvcTest(controllers = DepartmentController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class DepartmentControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DepartmentService departmentService;

    @MockBean
    private MajorMapper majorMapper;

    @MockBean
    private TeacherMapper teacherMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // delete() 里按方法引用构造 LambdaQueryWrapper，MP 3.5.5 解析依赖 TableInfo 缓存
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Department.class);
        TableInfoHelper.initTableInfo(assistant, Major.class);
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
    }

    // ---------- 类级 @PreAuthorize("hasRole('ADMIN')")：读接口同样拦截 ----------

    @Test
    @DisplayName("管理员 GET /api/department/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(departmentService.list()).thenReturn(List.of(department(1L, "计算机学院")));

        mockMvc.perform(get("/api/department/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].name").value("计算机学院"));
    }

    @Test
    @DisplayName("学生 GET /api/department/list → 403, code=403（类级 @PreAuthorize 对读接口同样生效）")
    void list_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/department/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(departmentService);
    }

    @Test
    @DisplayName("教师 GET /api/department/1 → 403, code=403（类级 @PreAuthorize 仅 ADMIN）")
    void getById_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/department/1").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(departmentService);
    }

    // ---------- T-1.1 越权矩阵补格：page/save/update/delete 四端点此前无端点级 403 断言 ----------

    @Test
    @DisplayName("T-1.1 学生 GET /api/department/page → 403, code=403（page 此前零断言）")
    void page_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/department/page").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 POST /api/department → 403, code=403（新增院系仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/department")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"计算机学院\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 PUT /api/department → 403, code=403（修改院系仅 ADMIN）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/department")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"计算机学院\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 DELETE /api/department/1 → 403, code=403（删除院系仅 ADMIN）")
    void delete_asStudent_returns403() throws Exception {
        mockMvc.perform(delete("/api/department/1").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 新增/修改：无字段校验，透传服务层 ----------

    @Test
    @DisplayName("管理员新增院系 → 200, code=200（透传 save，无字段校验）")
    void save_asAdmin_returns200() throws Exception {
        mockMvc.perform(post("/api/department")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"计算机学院\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        ArgumentCaptor<Department> captor = ArgumentCaptor.forClass(Department.class);
        verify(departmentService).save(captor.capture());
        assertEquals("计算机学院", captor.getValue().getName());
    }

    @Test
    @DisplayName("管理员修改院系 → 200, code=200（透传 updateById，无字段校验）")
    void update_asAdmin_returns200() throws Exception {
        mockMvc.perform(put("/api/department")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"软件学院\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Department> captor = ArgumentCaptor.forClass(Department.class);
        verify(departmentService).updateById(captor.capture());
        assertEquals(1L, captor.getValue().getId());
        assertEquals("软件学院", captor.getValue().getName());
    }

    // ---------- 删除 DELETE /api/department/{id} ----------

    @Test
    @DisplayName("管理员删除院系但院系下还有专业 → HTTP 200, code=500（既有约定：冲突走 200/500）")
    void delete_withMajors_http200WithCode500() throws Exception {
        when(majorMapper.selectCount(any())).thenReturn(2L);
        when(teacherMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/department/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("院系下还有专业或教师，不能删除"));

        verify(departmentService, never()).removeById(anyLong());
    }

    @Test
    @DisplayName("管理员删除院系但院系下还有教师 → HTTP 200, code=500（冲突条件的另一分支）")
    void delete_withTeachersOnly_http200WithCode500() throws Exception {
        when(majorMapper.selectCount(any())).thenReturn(0L);
        when(teacherMapper.selectCount(any())).thenReturn(1L);

        mockMvc.perform(delete("/api/department/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("院系下还有专业或教师，不能删除"));

        verify(departmentService, never()).removeById(anyLong());
    }

    @Test
    @DisplayName("管理员删除干净院系（无专业无教师） → 200, code=200")
    void delete_cleanDepartment_returns200() throws Exception {
        when(majorMapper.selectCount(any())).thenReturn(0L);
        when(teacherMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/department/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(departmentService).removeById(1L);
    }

    @Test
    @DisplayName("未带 token DELETE /api/department/1 → 401, code=401（entryPoint）")
    void delete_withoutToken_returns401() throws Exception {
        mockMvc.perform(delete("/api/department/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(departmentService, majorMapper, teacherMapper);
    }

    // ---------- fixtures ----------

    private static Department department(Long id, String name) {
        Department d = new Department();
        d.setId(id);
        d.setName(name);
        return d;
    }
}
