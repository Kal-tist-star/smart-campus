package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Department;
import com.smartcampus.entity.Major;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.DepartmentMapper;
import com.smartcampus.mapper.MajorMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/user")
public class UserController {

    private static final String ROLE_STUDENT = "STUDENT";
    private static final String ROLE_TEACHER = "TEACHER";
    private static final String ROLE_ADMIN = "ADMIN";

    /** 手机号：允许一个前导 +，其余只能是数字或 -，去掉 + - 后必须是 7~20 位数字 */
    private static final String PHONE_LOOSE = "\\+?[0-9][0-9-]*";

    private final UserMapper userMapper;
    private final StudentMapper studentMapper;
    private final TeacherMapper teacherMapper;
    private final ClazzMapper clazzMapper;
    private final MajorMapper majorMapper;
    private final DepartmentMapper departmentMapper;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserMapper userMapper,
                          StudentMapper studentMapper,
                          TeacherMapper teacherMapper,
                          ClazzMapper clazzMapper,
                          MajorMapper majorMapper,
                          DepartmentMapper departmentMapper,
                          PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.studentMapper = studentMapper;
        this.teacherMapper = teacherMapper;
        this.clazzMapper = clazzMapper;
        this.majorMapper = majorMapper;
        this.departmentMapper = departmentMapper;
        this.passwordEncoder = passwordEncoder;
    }

    // ------------------------------------------------------------------
    // 原有的轻量接口，保留不动（MainLayout / 登录后的角色探测仍在用）
    // ------------------------------------------------------------------

    @GetMapping("/info")
    public Result<Map<String, Object>> info(Authentication authentication) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, authentication.getName()));
        Map<String, Object> data = new HashMap<>();
        data.put("username", authentication.getName());
        data.put("realName", user == null ? authentication.getName() : user.getRealName());
        data.put("role", user == null ? "" : user.getRole());
        data.put("authorities", authentication.getAuthorities());
        return Result.ok(data);
    }

    @GetMapping("/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<String> admin() {
        return Result.ok("管理员权限验证通过");
    }

    // ------------------------------------------------------------------
    // 任务7：个人信息读取 / 修改 / 改密码
    // ------------------------------------------------------------------

    /**
     * 当前登录用户的完整档案。学生/教师/管理员共用同一个结构，前端按键值对渲染。
     */
    @GetMapping("/profile")
    public Result<Map<String, Object>> profile(Authentication authentication) {
        return Result.ok(buildProfile(authentication.getName()));
    }

    /**
     * 修改联系方式。
     * <ul>
     *   <li>学生写 student.phone，教师写 teacher.phone，管理员写 sys_user.email；</li>
     *   <li>student / teacher 两表没有 email 列，前端对这两类账号提交的 email 静默忽略（不报错、不落库）；</li>
     *   <li>管理员在 sys_user 里没有 phone 列，phone 同样静默忽略；</li>
     *   <li>字段未出现在 body 里表示「不修改」，出现空串表示「清空」。</li>
     * </ul>
     */
    @PutMapping("/profile")
    public Result<Map<String, Object>> updateProfile(Authentication authentication,
                                                     @RequestBody(required = false) Map<String, String> body) {
        String username = authentication.getName();
        String role = currentRole(username);

        boolean hasPhone = body != null && body.containsKey("phone");
        boolean hasEmail = body != null && body.containsKey("email");
        String phone = hasPhone ? trimToNull(body.get("phone")) : null;
        String email = hasEmail ? trimToNull(body.get("email")) : null;

        if (phone != null) {
            validatePhone(phone);
        }
        // 列宽保护：email 列 VARCHAR(100)，超长先拦在业务层，避免 MySQL 严格模式抛 500
        if (email != null && email.length() > 100) {
            throw new IllegalArgumentException("邮箱长度不能超过 100 个字符");
        }

        if (ROLE_ADMIN.equals(role)) {
            // 管理员档案在 sys_user：只有 email 可写，phone 无对应列
            if (hasEmail) {
                userMapper.update(null, new UpdateWrapper<User>()
                        .set("email", email)
                        .eq("username", username));
            }
        } else if (ROLE_TEACHER.equals(role)) {
            // teacher 表没有 email 列：email 静默忽略
            if (hasPhone) {
                teacherMapper.update(null, new UpdateWrapper<Teacher>()
                        .set("phone", phone)
                        .eq("teacher_no", username));
            }
        } else {
            // student 表没有 email 列：email 静默忽略
            if (hasPhone) {
                studentMapper.update(null, new UpdateWrapper<Student>()
                        .set("phone", phone)
                        .eq("student_no", username));
            }
        }

        return Result.ok(buildProfile(username));
    }

    /**
     * 修改登录密码。
     * <p>说明：项目没有 token 版本号 / 黑名单之外的吊销机制，改完密码后已签发的旧 JWT
     * 在过期前仍然可用。这里按任务约定不做吊销，只保证新密码立即生效。</p>
     */
    @PutMapping("/password")
    public Result<Void> changePassword(Authentication authentication,
                                       @RequestBody(required = false) Map<String, String> body) {
        String username = authentication.getName();
        String oldPassword = body == null ? null : body.get("oldPassword");
        String newPassword = body == null ? null : body.get("newPassword");

        User user = userMapper.selectOne(new QueryWrapper<User>().eq("username", username));
        if (user == null || oldPassword == null || !passwordEncoder.matches(oldPassword, user.getPassword())) {
            // 项目惯例：RuntimeException → HTTP 200 + code 500 + message，前端直接弹 message
            throw new RuntimeException("原密码不正确");
        }
        if (newPassword == null || newPassword.length() < 6) {
            throw new IllegalArgumentException("新密码至少 6 位");
        }
        if (newPassword.equals(oldPassword)) {
            throw new IllegalArgumentException("新密码不能与原密码相同");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        // 置空 time 字段，交给 MySQL 的 ON UPDATE CURRENT_TIMESTAMP 维护，避免把读出来的旧值写回去
        user.setUpdateTime(null);
        userMapper.updateById(user);
        return Result.ok();
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /**
     * 组装 profile。先由 sys_user 决定角色，再按角色补档案；任何一环查不到都只降级为空值，
     * 不让 500 冒出去（刚建号还没建档、只建了 student 没建 sys_user 的情况都要能打开页面）。
     */
    private Map<String, Object> buildProfile(String username) {
        User sysUser = userMapper.selectOne(new QueryWrapper<User>().eq("username", username));
        String role = currentRole(sysUser);
        String displayRole = roleLabel(role);

        String name = null;
        String phone = null;
        String email = null;
        Map<String, Object> extra = new LinkedHashMap<>();

        if (ROLE_ADMIN.equals(role)) {
            name = sysUser == null ? null : sysUser.getRealName();
            email = str(oneRow(userMapper.selectMaps(new QueryWrapper<User>()
                    .select("email")
                    .eq("username", username))).get("email"));
            // 管理员没有学号/工号维度，extra 留空 map，前端按空对象处理
        } else if (ROLE_TEACHER.equals(role)) {
            // Teacher 实体暂时没有 phone 字段（这次只加列不改实体），用显式别名取任意列
            Map<String, Object> t = oneRow(teacherMapper.selectMaps(new QueryWrapper<Teacher>()
                    .select("id", "teacher_no AS teacherNo", "name AS name", "title AS title",
                            "department_id AS departmentId", "phone AS phone")
                    .eq("teacher_no", username)));
            if (!t.isEmpty()) {
                name = str(t.get("name"));
                phone = str(t.get("phone"));
                extra.put("teacherNo", str(t.get("teacherNo")));
                extra.put("title", str(t.get("title")));
                Long teacherId = lng(t.get("id"));
                if ("辅导员".equals(t.get("title")) || (teacherId != null && clazzMapper.exists(
                        new LambdaQueryWrapper<Clazz>().eq(Clazz::getCounselorId, teacherId)))) {
                    displayRole = "辅导员";
                }
                Long deptId = lng(t.get("departmentId"));
                Department dept = deptId == null ? null : departmentMapper.selectById(deptId);
                extra.put("departmentName", dept == null ? null : dept.getName());
            }
        } else {
            role = ROLE_STUDENT;
            Map<String, Object> s = oneRow(studentMapper.selectMaps(new QueryWrapper<Student>()
                    .select("student_no AS studentNo", "name AS name", "class_id AS classId", "phone AS phone")
                    .eq("student_no", username)));
            if (!s.isEmpty()) {
                name = str(s.get("name"));
                phone = str(s.get("phone"));
                extra.put("studentNo", str(s.get("studentNo")));
                Long classId = lng(s.get("classId"));
                Clazz clazz = classId == null ? null : clazzMapper.selectById(classId);
                extra.put("className", clazz == null ? null : clazz.getName());
                Major major = clazz == null || clazz.getMajorId() == null
                        ? null : majorMapper.selectById(clazz.getMajorId());
                extra.put("majorName", major == null ? null : major.getName());
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("username", username);
        // 档案缺失时用登录名兜底，保证前端永远有 name 可显示
        data.put("name", name == null || name.isBlank() ? username : name);
        data.put("role", role);
        data.put("roleLabel", displayRole);
        data.put("phone", phone);
        data.put("email", email);
        data.put("extra", extra);
        return data;
    }

    /** sys_user 无记录 / role 为空 / 未知角色，一律按学生处理（学生是最常见的兜底身份） */
    private String currentRole(String username) {
        return currentRole(userMapper.selectOne(new QueryWrapper<User>().eq("username", username)));
    }

    private static String currentRole(User user) {
        if (user == null || user.getRole() == null || user.getRole().isBlank()) {
            return ROLE_STUDENT;
        }
        String role = user.getRole().toUpperCase();
        return ROLE_ADMIN.equals(role) || ROLE_TEACHER.equals(role) ? role : ROLE_STUDENT;
    }

    private static String roleLabel(String role) {
        return switch (role) {
            case ROLE_ADMIN -> "管理员";
            case ROLE_TEACHER -> "教师";
            default -> "学生";
        };
    }

    /**
     * 手机号校验：非空时允许一个前导 +，其余字符只能是数字或 -，去掉 + / - 后 7~20 位。
     * 失败抛 IllegalArgumentException，由 GlobalExceptionHandler 转成 HTTP 400。
     */
    private static void validatePhone(String phone) {
        if (!phone.matches(PHONE_LOOSE)) {
            throw new IllegalArgumentException("手机号格式不正确");
        }
        String digits = phone.replace("+", "").replace("-", "");
        // digits 7~20 位，同时总长不超过列宽 20，防止带 + / - 的长串被 MySQL 截断
        if (digits.length() < 7 || digits.length() > 20 || phone.length() > 20) {
            throw new IllegalArgumentException("手机号格式不正确");
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> oneRow(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            // 返回空 map 而不是 null，调用方可以省掉判空；has 判断用 get 出来的 null
            return new HashMap<>();
        }
        return rows.get(0);
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Long lng(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
