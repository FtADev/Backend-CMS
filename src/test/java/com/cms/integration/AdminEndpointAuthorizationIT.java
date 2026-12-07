package com.cms.integration;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 gate: every handler under {@code /api/v1/admin} must declare an explicit
 * permission check. This walks the running context (so new controllers are covered
 * automatically) and fails on a missing or blank {@link PreAuthorize}.
 */
class AdminEndpointAuthorizationIT extends AbstractIntegrationTest {

    private static final String ADMIN_PREFIX = "/api/v1/admin";

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void everyAdminHandlerDeclaresAnExplicitPermission() {
        List<String> missing = new ArrayList<>();
        int checked = 0;

        Map<String, Object> controllers = applicationContext.getBeansWithAnnotation(RestController.class);
        assertThat(controllers).isNotEmpty();

        for (Object bean : controllers.values()) {
            Class<?> controller = AopUtils.getTargetClass(bean);
            List<String> classPaths = requestPaths(controller);
            boolean classIsAdmin = classPaths.stream().anyMatch(path -> path.startsWith(ADMIN_PREFIX));

            for (Method method : controller.getMethods()) {
                List<String> methodPaths = requestPaths(method);
                if (methodPaths.isEmpty()) {
                    continue;
                }
                boolean methodIsAdmin = classIsAdmin
                        || methodPaths.stream().anyMatch(path -> path.startsWith(ADMIN_PREFIX));
                if (!methodIsAdmin) {
                    continue;
                }
                checked++;
                PreAuthorize annotation = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                if (annotation == null || annotation.value().isBlank()) {
                    missing.add(controller.getSimpleName() + "#" + method.getName());
                }
            }
        }

        assertThat(checked)
                .as("admin handlers discovered by reflection")
                .isGreaterThanOrEqualTo(20);
        assertThat(missing)
                .as("admin handlers without @PreAuthorize")
                .isEmpty();
        assertThat(controllers.values().stream()
                .map(bean -> AopUtils.getTargetClass(bean).getSimpleName())
                .toList())
                .as("reflection covers health, identity and content-model controllers")
                .contains("HealthController", "RoleController", "UserAdminController",
                        "ContentTypeController", "ComponentController", "EntryController",
                        "PublishingController", "LocaleController");
    }

    private static List<String> requestPaths(java.lang.reflect.AnnotatedElement element) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(element, RequestMapping.class);
        if (mapping == null) {
            return List.of();
        }
        List<String> paths = new ArrayList<>();
        paths.addAll(Arrays.asList(mapping.path()));
        paths.addAll(Arrays.asList(mapping.value()));
        return paths.isEmpty() ? List.of("") : paths;
    }
}
