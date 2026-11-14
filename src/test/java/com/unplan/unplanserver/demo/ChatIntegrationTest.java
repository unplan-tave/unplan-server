package com.unplan.unplanserver.demo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.unplan.unplanserver.domain.schedule.dto.request.ScheduleCreateRequest;
import com.unplan.unplanserver.domain.schedule.repository.ScheduleRepository;
import com.unplan.unplanserver.domain.schedule.service.ScheduleService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Real HTTP + JWT + existing services + DB. Only Gemini intent interpretation is replaced. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"demo", "test"})
class ChatIntegrationTest {
    @LocalServerPort int port;
    @Autowired ScheduleService schedules;
    @Autowired com.unplan.unplanserver.domain.recommendation.service.RecommendationService recommendations;
    @Autowired ScheduleRepository repository;
    @Autowired DemoReceiptRepository receipts;
    @Autowired jakarta.validation.Validator validator;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @MockitoBean ChatModel model;
    final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule()).setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    final HttpClient http = HttpClient.newHttpClient();
    String token, otherToken, session;
    Long member, other;
    static final String DATE = "2027-04-09";

    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        if ("true".equals(System.getenv("CHATBOT_TEST_POSTGRES"))) {
            r.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:55439/unplan_chatbot_demo_test");
            r.add("spring.datasource.username", () -> "unplan_demo");
            r.add("spring.datasource.password", () -> "unplan_demo_local_only");
            r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            r.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        } else {
            // Separate in-memory DB: committed HTTP tests must not leave rows in legacy test contexts.
            r.add("spring.datasource.url", () -> "jdbc:h2:mem:unplan_chatbot_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;NON_KEYWORDS=INTERVAL");
        }
    }
    @BeforeEach void setup() throws Exception {
        // Own test database only; never the running demo database.
        var first = request("POST", "/demo/login?user=1", Map.of(), null);
        var second = request("POST", "/demo/login?user=2", Map.of(), null);
        token = first.data.path("access_token").asText(); member = first.data.path("member_id").asLong();
        otherToken = second.data.path("access_token").asText(); other = second.data.path("member_id").asLong();
        for (var row : repository.findAll()) schedules.deleteSchedule(row.getMemberId(), row.getScheduleId());
        receipts.deleteAll(); reset(model); session = UUID.randomUUID().toString();
    }
    record Reply(int status, JsonNode data) {}
    Reply request(String method, String path, Object body, String auth) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(45));
        if (auth != null) b.header("Authorization", "Bearer " + auth);
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        else b.method(method, HttpRequest.BodyPublishers.noBody());
        var result = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(result.statusCode(), result.body().isBlank() ? json.nullNode() : json.readTree(result.body()));
    }
    Map<String, Object> body(String message, String requestId) {
        return Map.of("session_id", session, "request_id", requestId, "message", message);
    }
    Reply chat(Map<String, Object> intent, String message) throws Exception {
        doReturn(intent).when(model).interpret(anyString());
        return request("POST", "/demo/chat", body(message, UUID.randomUUID().toString()), token);
    }
    Map<String, Object> create(String title, String start, String end) {
        return Map.of("action", "CREATE", "title", title, "date", DATE, "start_time", start, "end_time", end);
    }
    Long seed(Long user, String title, String start, String end, boolean recurring) throws Exception {
        var fields = new LinkedHashMap<String, Object>(Map.of("title", title, "date", DATE, "start_time", start, "end_time", end,
                "condition_tag", "CORE_TASK", "is_remind_on", false, "location", "원래 장소", "memo", "원래 메모", "personal_tags", List.of("중요")));
        if (recurring) fields.put("recurrence", Map.of("freq", "DAILY", "interval", 1));
        return schedules.createSchedule(user, json.convertValue(fields, ScheduleCreateRequest.class)).getScheduleId();
    }
    @Test void taskRecommendationUsesRealSlotsAndOnlyBooksOnAcceptance() throws Exception {
        seed(member, "수업", "09:00", "10:00", false);
        var r = chat(Map.of("action", "RECOMMEND", "title", "학교 공부", "date", DATE,
                "duration_minutes", 60, "start_time", "08:00", "end_time", "12:00"), "내일 학교 공부 1시간 언제 하면 좋아?");
        assertThat(r.status).isEqualTo(200);
        assertThat(r.data.path("status").asText()).isEqualTo("recommended");
        assertThat(r.data.path("candidates").get(0).path("start_time").asText()).isEqualTo("10:15");
        assertThat(r.data.path("candidates").get(0).path("end_time").asText()).isEqualTo("11:15");
        assertThat(repository.count()).isEqualTo(1);
        String requestId = UUID.randomUUID().toString();
        doReturn(Map.of("action", "ACCEPT_RECOMMENDATION", "target_index", 1)).when(model).interpret(anyString());
        var accepted = request("POST", "/demo/chat", body("첫 번째 추천 시간에 추가해줘", requestId), token);
        assertThat(accepted.status).isEqualTo(200);
        assertThat(accepted.data.path("status").asText()).isEqualTo("done");
        request("POST", "/demo/chat", body("첫 번째 추천 시간에 추가해줘", requestId), token);
        assertThat(repository.count()).isEqualTo(2);
        assertThat(schedules.getSchedulesByDate(member, LocalDate.parse(DATE)))
                .anySatisfy(row -> { assertThat(row.getTitle()).isEqualTo("학교 공부"); assertThat(row.getStartTime()).isEqualTo("10:15"); });
    }

    @Test void recommendationAsksForDurationAndResumesWithoutCreatingAQueueCard() throws Exception {
        var r = chat(Map.of("action", "RECOMMEND", "title", "공부", "date", DATE), "내일 공부 언제 할까?");
        assertThat(r.data.path("status").asText()).isEqualTo("question");
        assertThat(r.data.path("message").asText()).contains("소요시간");
        r = chat(Map.of("action", "CONTINUE", "duration_minutes", 60), "한 시간");
        assertThat(r.data.path("status").asText()).isEqualTo("recommended");
        assertThat(repository.count()).isZero();
        r = request("POST", "/demo/chat", body("첫 번째 추천에 추가", UUID.randomUUID().toString()), otherToken);
        assertThat(r.status).isEqualTo(200); // Other user gets their own empty pending state.
        assertThat(repository.count()).isZero();
    }

    @Test void changedCalendarCannotAcceptOldRecommendation() throws Exception {
        chat(Map.of("action", "RECOMMEND", "title", "공부", "date", DATE,
                "duration_minutes", 60, "start_time", "09:00", "end_time", "11:00"), "공부 추천");
        seed(member, "새 일정", "09:00", "10:00", false);
        var r = chat(Map.of("action", "ACCEPT_RECOMMENDATION", "target_index", 1), "첫 번째 추천에 추가");
        assertThat(r.data.path("status").asText()).isEqualTo("question");
        assertThat(r.data.path("message").asText()).contains("다시 추천");
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test void recommendationWithNoRoomDoesNotFallBackToListing() throws Exception {
        seed(member, "수업", "09:00", "12:00", false);
        var r = chat(Map.of("action", "RECOMMEND", "title", "공부", "date", DATE,
                "duration_minutes", 60, "start_time", "09:00", "end_time", "12:00"), "수업 중 공부 추천");
        assertThat(r.data.path("status").asText()).isEqualTo("question");
        assertThat(r.data.path("message").asText()).contains("빈 시간이 없습니다");
        assertThat(r.data.path("candidates")).isEmpty();
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test void generalRecommendationUsesExistingConditionServiceAndQueueAcceptance() throws Exception {
        var queue = schedules.createSchedule(member, json.convertValue(Map.of("title", "밀린 공부", "date", DATE,
                "estimated_time", 60, "condition_tag", "RECOVERY", "is_remind_on", false), ScheduleCreateRequest.class));
        var r = chat(Map.of("action", "RECOMMEND", "date", DATE), "내일 할 일 추천해줘");
        assertThat(r.status).isEqualTo(200);
        assertThat(r.data.path("status").asText()).isEqualTo("recommended");
        assertThat(r.data.path("candidates").get(0).path("title").asText()).isEqualTo("밀린 공부");
        assertThat(repository.findById(queue.getScheduleId()).orElseThrow().getIsQueue()).isTrue();
        r = chat(Map.of("action", "ACCEPT_RECOMMENDATION", "target_index", 1), "첫 번째 추천에 추가");
        assertThat(r.data.path("status").asText()).isEqualTo("done");
        assertThat(repository.count()).isEqualTo(1);
        assertThat(repository.findById(queue.getScheduleId()).orElseThrow().getIsQueue()).isFalse();
    }

    @Test void createAndReadActualDbAndHttpList() throws Exception {
        var r = chat(create("팀 회의", "15:00", "16:00"), "내일 오후 3시부터 4시까지 팀 회의 추가해줘");
        assertThat(r.status).isEqualTo(200); assertThat(r.data.path("status").asText()).isEqualTo("done");
        assertThat(repository.count()).isEqualTo(1);
        var list = request("GET", "/demo/schedules?date=" + DATE, null, token);
        assertThat(list.data.get(0).path("title").asText()).isEqualTo("팀 회의");
        assertThat(list.data.get(0).path("condition_tag").asText()).isEqualTo("DAILY_TASK");
        verify(model).interpret(argThat(c -> c.contains("Asia/Seoul") && c.contains("현재시각=")));
    }
    @Test void missingDurationContinuesWithoutInventingEnd() throws Exception {
        var r = chat(Map.of("action", "CREATE", "title", "팀 회의", "date", DATE, "start_time", "15:00"), "내일 3시에 팀 회의 추가");
        assertThat(r.data.path("message").asText()).contains("소요시간"); assertThat(repository.count()).isZero();
        r = chat(Map.of("action", "CONTINUE", "duration_minutes", 60), "한 시간");
        assertThat(r.data.path("status").asText()).isEqualTo("done");
        assertThat(repository.findAll().getFirst().getEndTime()).isEqualTo(LocalTime.of(16,0));
    }
    @Test void searchedUpdateAndFollowupPreserveOtherFields() throws Exception {
        Long id = seed(member, "팀 회의", "15:00", "16:00", false);
        var moved = chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "팀 회의", "shift_minutes", 60), "회의 한 시간 미뤄줘");
        assertThat(moved.data.path("status").asText()).isEqualTo("done");
        var r = chat(Map.of("action", "UPDATE", "use_selected", true, "location", "홍대입구"), "그 회의 장소를 홍대입구로");
        assertThat(r.status).isEqualTo(200);
        var d = schedules.getScheduleDetail(member, id);
        assertThat(d.getStartTime()).isEqualTo("16:00"); assertThat(d.getEndTime()).isEqualTo("17:00");
        assertThat(d.getLocation()).isEqualTo("홍대입구"); assertThat(d.getMemo()).isEqualTo("원래 메모");
        assertThat(d.getConditionTag().name()).isEqualTo("CORE_TASK"); assertThat(d.getPersonalTags()).containsExactly("중요");
    }
    @Test void duplicateTitlesRequireSelectionAndContinue() throws Exception {
        Long a = seed(member, "팀 회의", "09:00", "10:00", false);
        Long b = seed(member, "팀 회의", "15:00", "16:00", false);
        var r = chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "팀 회의", "location", "홍대입구"), "팀 회의 장소 변경");
        assertThat(r.data.path("status").asText()).isEqualTo("selection"); assertThat(r.data.path("candidates").size()).isEqualTo(2);
        assertThat(schedules.getScheduleDetail(member, b).getLocation()).isEqualTo("원래 장소");
        r = chat(Map.of("action", "CONTINUE", "target_index", 2), "두 번째 거");
        assertThat(r.data.path("status").asText()).isEqualTo("done");
        assertThat(schedules.getScheduleDetail(member, a).getLocation()).isEqualTo("원래 장소");
        assertThat(schedules.getScheduleDetail(member, b).getLocation()).isEqualTo("홍대입구");
    }
    @Test void deletionRequiresMatchingSessionAndUserThenIsIdempotent() throws Exception {
        seed(member, "팀 회의", "15:00", "16:00", false);
        var r = chat(Map.of("action", "DELETE", "search_date", DATE, "keyword", "팀 회의"), "팀 회의 삭제");
        String confirm = r.data.path("confirmation_token").asText(); assertThat(repository.count()).isEqualTo(1);
        var body = Map.of("session_id", session, "request_id", UUID.randomUUID().toString(), "confirmation_token", confirm);
        assertThat(request("POST", "/demo/chat", body, otherToken).status).isEqualTo(400);
        assertThat(request("POST", "/demo/chat", Map.of("session_id", UUID.randomUUID().toString(), "request_id", UUID.randomUUID().toString(), "confirmation_token", confirm), token).status).isEqualTo(400);
        assertThat(repository.count()).isEqualTo(1);
        assertThat(request("POST", "/demo/chat", body, token).data.path("status").asText()).isEqualTo("done");
        assertThat(request("POST", "/demo/chat", body, token).data.path("status").asText()).isEqualTo("done");
        assertThat(repository.count()).isZero();
    }
    @Test void foreignSchedulesAndInventedIdsCannotBeUsed() throws Exception {
        Long id = seed(other, "비밀 회의", "15:00", "16:00", false);
        assertThat(request("GET", "/schedule/" + id, null, token).status).isEqualTo(404);
        var r = chat(Map.of("action", "DELETE", "search_date", DATE, "keyword", "비밀"), "비밀 회의 삭제");
        assertThat(r.data.path("message").asText()).contains("없습니다");
        r = chat(Map.of("action", "DELETE", "schedule_id", id), "이 ID 삭제");
        assertThat(r.status).isEqualTo(400); assertThat(repository.count()).isEqualTo(1);
        assertThat(request("POST", "/demo/chat", body("요청", UUID.randomUUID().toString()), null).status).isIn(401,403);
    }
    @Test void overlapErrorRollsBackAndIsNotReportedAsSuccess() throws Exception {
        seed(member, "기존 회의", "15:00", "16:00", false);
        var r = chat(create("겹치는 회의", "15:30", "16:30"), "회의 추가");
        assertThat(r.status).isEqualTo(400); assertThat(r.data.path("status").asText()).isEqualTo("error");
        assertThat(r.data.path("message").asText()).contains("겹"); assertThat(repository.count()).isEqualTo(1);
    }
    @Test void failedUpdateRollsBackOriginalSchedule() throws Exception {
        Long id = seed(member, "회의", "10:00", "11:00", false);
        seed(member, "다른 회의", "12:00", "13:00", false);
        var r = chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "회의", "target_index", 99, "shift_minutes", 120), "이동");
        assertThat(r.status).isEqualTo(400);
        r = chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "회의", "shift_minutes", 120), "회의 이동");
        assertThat(r.data.path("status").asText()).isEqualTo("selection");
        r = chat(Map.of("action", "CONTINUE", "target_index", 1), "첫 번째");
        assertThat(r.status).isEqualTo(400); assertThat(schedules.getScheduleDetail(member, id).getStartTime()).isEqualTo("10:00");
    }
    @Test void sameRequestCannotCreateTwiceOrChangePayload() throws Exception {
        when(model.interpret(anyString())).thenReturn(create("회의", "15:00", "16:00"));
        var b = body("회의 추가", UUID.randomUUID().toString());
        var r = request("POST", "/demo/chat", b, token);
        assertThat(request("POST", "/demo/chat", b, token).data).isEqualTo(r.data); assertThat(repository.count()).isEqualTo(1);
        assertThat(request("POST", "/demo/chat", body("다른 요청", (String)b.get("request_id")), token).status).isEqualTo(400);
        verify(model, times(1)).interpret(anyString());
    }
    @Test void concurrentRetriesOnlyExecuteOnce() throws Exception {
        when(model.interpret(anyString())).thenReturn(create("회의", "15:00", "16:00"));
        var b = body("회의 추가", UUID.randomUUID().toString());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> request("POST", "/demo/chat", b, token));
            var c = pool.submit(() -> request("POST", "/demo/chat", b, token));
            assertThat(a.get().data).isEqualTo(c.get().data);
        }
        assertThat(repository.count()).isEqualTo(1); verify(model, times(1)).interpret(anyString());
    }
    @Test void modelFailureAndInvalidArgumentsHaveNoDbEffects() throws Exception {
        when(model.interpret(anyString())).thenThrow(new IllegalStateException("Gemini 호출 실패"));
        assertThat(request("POST", "/demo/chat", body("추가", UUID.randomUUID().toString()), token).status).isEqualTo(502);
        assertThat(chat(Map.of("action", "DROP_TABLE"), "삭제").status).isEqualTo(400);
        assertThat(chat(Map.of("action", "CREATE", "date", "내일"), "추가").status).isEqualTo(400);
        assertThat(chat(Map.of("action", "CREATE", "duration_minutes", 1.5), "추가").status).isEqualTo(400);
        assertThat(chat(Map.of("action", "CREATE", "recurrence", Map.of()), "추가").status).isEqualTo(400);
        assertThat(repository.count()).isZero();
    }
    @Test void recurringSourceIsNeverModifiedOrDeleted() throws Exception {
        Long id = seed(member, "반복 회의", "15:00", "16:00", true);
        var r = chat(Map.of("action", "DELETE", "search_date", DATE, "keyword", "반복 회의"), "회의 삭제");
        assertThat(r.data.path("message").asText()).contains("지원하지"); assertThat(r.data.has("confirmation_token")).isFalse();
        r = chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "반복 회의", "location", "새 장소"), "회의 장소 변경");
        assertThat(r.data.path("message").asText()).contains("지원하지");
        assertThat(schedules.getScheduleDetail(member, id).getLocation()).isEqualTo("원래 장소");
    }
    @Test void staleDeleteConfirmationCannotDeleteEditedSchedule() throws Exception {
        Long id = seed(member, "회의", "15:00", "16:00", false);
        var r = chat(Map.of("action", "DELETE", "search_date", DATE, "keyword", "회의"), "회의 삭제");
        var change = json.convertValue(Map.of("location", "다른 앱에서 바꾼 장소"), com.unplan.unplanserver.domain.schedule.dto.request.ScheduleUpdateRequest.class);
        schedules.updateSchedule(member, id, change);
        r = request("POST", "/demo/chat", Map.of("session_id", session, "request_id", UUID.randomUUID().toString(), "confirmation_token", r.data.path("confirmation_token").asText()), token);
        assertThat(r.status).isEqualTo(400); assertThat(repository.count()).isEqualTo(1);
    }
    @Test void ambiguousTimeDoesNotChangeSchedule() throws Exception {
        seed(member, "회의", "15:00", "16:00", false);
        var r = chat(Map.of("action", "CLARIFY", "question", "오전/오후 중 언제이며 시작/종료 중 어느 시각인가요?"), "5시로 바꿔줘");
        assertThat(r.data.path("status").asText()).isEqualTo("question"); assertThat(repository.findAll().getFirst().getStartTime()).isEqualTo(LocalTime.of(15,0));
    }
    @Test void ambiguousFollowupResumesAfterClarification() throws Exception {
        Long id = seed(member, "회의", "15:00", "16:00", false);
        chat(Map.of("action", "UPDATE", "search_date", DATE, "keyword", "회의"), "회의 수정");
        var r = chat(Map.of("action", "CLARIFY", "resume_action", "UPDATE", "question", "시작과 종료 시각인가요?"), "5시로");
        assertThat(r.data.path("status").asText()).isEqualTo("question");
        r = chat(Map.of("action", "CONTINUE", "start_time", "17:00", "end_time", "18:00"), "오후 5시부터 6시로");
        assertThat(r.data.path("status").asText()).isEqualTo("done");
        assertThat(schedules.getScheduleDetail(member, id).getStartTime()).isEqualTo("17:00");
    }
    @Test void journalPreventsDuplicateAfterLosingAllMemoryState() throws Exception {
        var b = body("회의 추가", UUID.randomUUID().toString());
        when(model.interpret(anyString())).thenReturn(create("회의", "15:00", "16:00"));
        request("POST", "/demo/chat", b, token);
        var restarted = new ChatService(schedules, model, receipts, validator, transactionManager, recommendations);
        var r = restarted.handle(member, session, (String)b.get("request_id"), "회의 추가", null);
        assertThat(r.get("status")).isEqualTo("done"); assertThat(repository.count()).isEqualTo(1);
        verify(model, times(1)).interpret(anyString());
    }
    @Test void listAndEmptyResultUseRequestedDate() throws Exception {
        var r = chat(Map.of("action", "LIST", "search_date", DATE), "그날 일정 조회");
        assertThat(r.data.path("date").asText()).isEqualTo(DATE); assertThat(r.data.path("candidates")).isEmpty();
    }
    @Test void appCanVerifyDemoServerAndUseWebCorsWithoutAuthentication() throws Exception {
        var info = request("GET", "/demo/info", null, null);
        assertThat(info.status).isEqualTo(200);
        assertThat(info.data.path("mode").asText()).isEqualTo("unplan-local-chatbot-demo");
        var preflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/demo/chat"))
                .header("Origin", "http://localhost:18081")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        var response = http.send(preflight, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains("http://localhost:18081");
    }
}
