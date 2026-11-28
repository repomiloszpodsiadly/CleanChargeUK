package com.codibly.cleanchargebackend.identity.api.controller;

import com.codibly.cleanchargebackend.identity.api.dto.SessionBootstrapResponse;
import com.codibly.cleanchargebackend.identity.application.SessionBootstrapResult;
import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookiePolicy;
import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookieReader;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/session")
public class SessionController {

    private final SessionService sessionService;
    private final SessionCookieReader cookieReader;
    private final SessionCookiePolicy cookiePolicy;

    public SessionController(SessionService sessionService, SessionCookieReader cookieReader,
                             SessionCookiePolicy cookiePolicy) {
        this.sessionService = sessionService;
        this.cookieReader = cookieReader;
        this.cookiePolicy = cookiePolicy;
    }

    @GetMapping("/csrf")
    public ResponseEntity<Void> csrfBootstrap() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping
    public ResponseEntity<SessionBootstrapResponse> bootstrap(HttpServletRequest request) {
        SessionBootstrapResult result = sessionService.bootstrap(cookieReader.read(request));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookiePolicy.sessionCookie(result.token(), result.maxAgeSeconds()).toString())
                .cacheControl(CacheControl.noStore())
                .body(new SessionBootstrapResponse(result.expiresAt()));
    }
}
