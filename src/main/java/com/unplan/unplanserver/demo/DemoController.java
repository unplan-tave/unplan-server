package com.unplan.unplanserver.demo;

import com.unplan.unplanserver.domain.auth.dto.GoogleUserInfoDto;
import com.unplan.unplanserver.domain.member.entity.Member;
import com.unplan.unplanserver.domain.member.repository.MemberRepository;
import com.unplan.unplanserver.domain.schedule.service.ScheduleService;
import com.unplan.unplanserver.global.exception.CustomException;
import com.unplan.unplanserver.util.JwtUtil;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

@RestController
@Profile("demo")
@RequestMapping("/demo")
public class DemoController {
    private final ChatService chat;
    private final ScheduleService schedules;
    private final MemberRepository members;
    private final JwtUtil jwt;
    public DemoController(ChatService chat, ScheduleService schedules, MemberRepository members, JwtUtil jwt) {
        this.chat = chat; this.schedules = schedules; this.members = members; this.jwt = jwt;
    }
    @GetMapping(value = {"", "/"}, produces = MediaType.TEXT_HTML_VALUE)
    public ClassPathResource page() { return new ClassPathResource("demo/chat.html"); }

    @GetMapping("/info")
    public Map<String, Object> info() {
        return Map.of("mode", "unplan-local-chatbot-demo", "timezone", "Asia/Seoul",
                "today", LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
    }

    /** Only demo accounts, never an arbitrary supplied member ID. */
    @PostMapping("/login")
    public synchronized Map<String, Object> login(@RequestParam(defaultValue = "1") int user) {
        if (user != 1 && user != 2) throw new IllegalArgumentException("테스트 사용자는 1 또는 2입니다.");
        String oauth = "unplan-local-chatbot-demo-" + user;
        Member member = members.findByOauthId(oauth).orElseGet(() -> members.saveAndFlush(
                Member.fromGoogle(new GoogleUserInfoDto(oauth, "데모 사용자 " + user, "demo" + user + "@unplan.invalid"))));
        return Map.of("access_token", jwt.createJwt(member.getMemberId(), "USER", true), "member_id", member.getMemberId(),
                "nickname", member.getNickname(), "today", LocalDate.now(ZoneId.of("Asia/Seoul")).toString(), "timezone", "Asia/Seoul");
    }
    public record ChatRequest(String sessionId, String requestId, String message, String confirmationToken) {}
    @PostMapping("/chat")
    public Map<String, Object> chat(@AuthenticationPrincipal Long member, @RequestBody ChatRequest req) {
        return chat.handle(member, req.sessionId(), req.requestId(), req.message(), req.confirmationToken());
    }
    @GetMapping("/schedules")
    public List<?> list(@AuthenticationPrincipal Long member, @RequestParam LocalDate date) {
        return schedules.getSchedulesByDate(member, date).stream()
                .map(s -> schedules.getScheduleDetail(member, s.getScheduleId())).toList();
    }
    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, DateTimeException.class, CustomException.class})
    public ResponseEntity<Map<String, Object>> error(RuntimeException e) {
        HttpStatus status = e instanceof IllegalStateException ? HttpStatus.BAD_GATEWAY : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of("status", "error", "message", e.getMessage() == null ? "요청을 처리할 수 없습니다." : e.getMessage()));
    }
}
