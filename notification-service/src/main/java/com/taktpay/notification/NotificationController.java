package com.taktpay.notification;

import com.taktpay.common.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class NotificationController {

    private static final int MAX_LIMIT = 100;

    private final NotificationRepository notifications;

    NotificationController(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/api/notifications")
    List<NotificationResponse> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(defaultValue = "20") int limit) {
        int safeLimit = Math.clamp(limit, 1, MAX_LIMIT);
        return notifications.findByUserIdOrderByIdDesc(CurrentUser.from(jwt).id(), Limit.of(safeLimit)).stream()
                .map(n -> new NotificationResponse(n.getId(), n.getTitle(), n.getBody(), n.getCreatedAt()))
                .toList();
    }

    record NotificationResponse(long id, String title, String body, Instant createdAt) {}
}
