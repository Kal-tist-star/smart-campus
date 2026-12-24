package com.smartcampus.web;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仅供测试的探针端点：不连任何 service，把安全链放进 SecurityContext 的身份原样吐回。
 *
 * <p>JwtAuthenticationFilterTest 用它断言「过滤器到底有没有给下游赋权」：
 * 放行 → 200 + 身份信息；不赋权（吊销/伪造/无 token）→ URL 层 anyRequest().authenticated()
 * 拦下 → 401。这是吊销接线守护的直接观测点。
 */
@RestController
public class SecurityProbeController {

    @GetMapping("/api/test/whoami")
    public Map<String, Object> whoami(Authentication authentication) {
        List<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", authentication.getName());
        body.put("authorities", authorities);
        return body;
    }
}
