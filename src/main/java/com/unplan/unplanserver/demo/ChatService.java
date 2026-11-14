package com.unplan.unplanserver.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.unplan.unplanserver.domain.schedule.dto.request.*;
import com.unplan.unplanserver.domain.schedule.dto.response.ScheduleDetailResponse;
import com.unplan.unplanserver.domain.schedule.service.ScheduleService;
import jakarta.validation.Validator;
import com.unplan.unplanserver.domain.recommendation.service.RecommendationService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service
@Profile("demo")
public class ChatService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> FIELDS = Set.of("action", "resume_action", "search_date", "keyword", "title", "date", "start_time", "end_time", "location", "memo", "question", "duration_minutes", "shift_minutes", "target_index", "use_selected");
    private final ScheduleService schedules;
    private final ChatModel model;
    private final RecommendationService recommendations;
    private final DemoReceiptRepository receipts;
    private final Validator validator;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule()).setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final Map<String, Session> sessions = new LinkedHashMap<>();

    static class Session {
        Instant touched = Instant.now();
        Map<String, Object> pending = new LinkedHashMap<>();
        List<Long> candidates = new ArrayList<>();
        List<Map<String, Object>> suggestions = new ArrayList<>();
        List<Long> recommendationIds = new ArrayList<>();
        Instant suggestedUntil;
        Long selected;
        List<String> history = new ArrayList<>();
        String confirmation;
        String snapshot;
        Long deleteId;
        Instant confirmUntil;
    }
    public ChatService(ScheduleService schedules, ChatModel model, DemoReceiptRepository receipts, Validator validator, PlatformTransactionManager tm, RecommendationService recommendations) {
        this.schedules = schedules; this.model = model; this.recommendations = recommendations; this.receipts = receipts; this.validator = validator;
        this.tx = new TransactionTemplate(tm);
    }

    /** One local JVM serializes execution; persistent receipts protect retries across restarts too. */
    public synchronized Map<String, Object> handle(Long member, String sessionId, String requestId, String message, String confirmation) {
        if (member == null) throw new IllegalArgumentException("로그인이 필요합니다.");
        if (sessionId == null || requestId == null) throw new IllegalArgumentException("session_id와 request_id가 필요합니다.");
        UUID.fromString(sessionId); UUID.fromString(requestId);
        if ((message == null || message.isBlank()) == (confirmation == null || confirmation.isBlank()))
            throw new IllegalArgumentException("메시지 또는 삭제 확인 중 하나를 보내 주세요.");
        if (message != null && message.length() > 2000) throw new IllegalArgumentException("메시지는 2000자 이하여야 합니다.");
        String key = member + ":" + sessionId;
        String receiptId = key + ":" + requestId;
        String fingerprint = hash(String.valueOf(message) + "\n" + confirmation);
        var old = receipts.findById(receiptId);
        if (old.isPresent()) {
            if (!old.get().getFingerprint().equals(fingerprint)) throw new IllegalArgumentException("같은 request_id에 다른 요청을 보낼 수 없습니다.");
            return read(old.get().getResponse());
        }
        sessions.entrySet().removeIf(e -> e.getValue().touched.isBefore(Instant.now().minusSeconds(3600)));
        if (!sessions.containsKey(key) && sessions.size() >= 200) sessions.remove(sessions.keySet().iterator().next());
        Session s = sessions.computeIfAbsent(key, k -> new Session());
        s.touched = Instant.now();
        // Model interpretation has no DB effects. A failed call leaves the previous pending request usable.
        Map<String, Object> command = confirmation == null
                ? (message.matches("(?s).*(매일|매주|매월|매년|반복|주마다|달마다).*")
                    ? Map.of("action", "UNSUPPORTED") : validate(model.interpret(context(member, s, message)))) : null;
        if (message != null) {
            s.history.add("사용자: " + message);
            while (s.history.size() > 12) s.history.removeFirst();
            // Any new turn invalidates an older delete button.
            s.confirmation = null;
        }
        Map<String, Object> result = tx.execute(status -> {
            Map<String, Object> reply = confirmation != null ? confirm(member, s, confirmation) : dispatch(member, s, command);
            receipts.saveAndFlush(new DemoReceipt(receiptId, fingerprint, write(reply)));
            return reply;
        });
        s.history.add("서버: " + result.get("message"));
        return result;
    }

    private String context(Long member, Session s, String message) {
        List<Object> candidates = new ArrayList<>();
        for (int i = 0; i < s.candidates.size(); i++) {
            try { candidates.add(summary(schedules.getScheduleDetail(member, s.candidates.get(i)), i + 1)); }
            catch (RuntimeException ignored) { /* stale candidate, revalidated before execution */ }
        }
        return "현재시각=" + ZonedDateTime.now(SEOUL) + " timezone=Asia/Seoul\n"
                + "pending=" + write(s.pending) + "\n서버 후보=" + write(candidates)
                + "\n선택=" + (s.selected == null ? "없음" : selectedSummary(member, s.selected))
                + "\n추천 후보=" + write(s.suggestions) + "\n최근대화=" + write(s.history) + "\n현재 사용자 요청=" + message;
    }
    private String selectedSummary(Long member, Long id) {
        try { return write(summary(schedules.getScheduleDetail(member, id), 1)); }
        catch (RuntimeException e) { return "삭제되었거나 접근 불가"; }
    }

    private Map<String, Object> dispatch(Long member, Session s, Map<String, Object> input) {
        String action = text(input, "action");
        if (action.equals("ACCEPT_RECOMMENDATION")) return acceptRecommendation(member, s, input);
        if (!action.equals("CONTINUE") && !action.equals("CLARIFY")) {
            s.suggestions.clear(); s.recommendationIds.clear();
        }
        if (action.equals("CLARIFY")) {
            if (text(input, "resume_action") != null) {
                var pending = new LinkedHashMap<String, Object>();
                if (text(input, "resume_action").equals(s.pending.get("action"))) pending.putAll(s.pending);
                pending.putAll(input);
                pending.put("action", pending.remove("resume_action")); pending.remove("question");
                s.pending = pending;
            }
            return reply("question", Optional.ofNullable(text(input, "question")).orElse("시작·종료 시각과 오전/오후를 구체적으로 알려 주세요."));
        }
        Map<String, Object> c = new LinkedHashMap<>();
        if (action.equals("CONTINUE")) {
            if (s.pending.isEmpty()) {
                Integer index = integer(input, "target_index");
                if (index != null && index > 0 && index <= s.candidates.size()) {
                    s.selected = s.candidates.get(index - 1);
                    schedules.getScheduleDetail(member, s.selected);
                    return reply("question", index + "번째 일정을 선택했습니다. 어떻게 변경할까요?");
                }
                return reply("question", "이어갈 요청이 없습니다. 원하는 작업과 날짜를 알려 주세요.");
            }
            c.putAll(s.pending);
            input.forEach((k, v) -> { if (!k.equals("action")) c.put(k, v); });
        } else c.putAll(input);
        action = text(c, "action");
        s.pending = new LinkedHashMap<>(c);
        if (action.equals("UNSUPPORTED")) { s.pending.clear(); return reply("question", "첫 버전은 반복 없는 단일 날짜 일정만 지원합니다. 반복·기간 일정은 변경하지 않았습니다."); }
        if (action.equals("RECOMMEND")) return recommend(member, s, c);
        if (action.equals("CREATE")) return create(member, s, c);
        if (action.equals("LIST")) {
            if (text(c, "search_date") == null) return reply("question", "어느 날짜의 일정을 보여 드릴까요?");
            var found = search(member, c);
            s.candidates = found; s.selected = found.size() == 1 ? found.getFirst() : null; s.pending.clear();
            var result = candidateReply(member, s, found.isEmpty() ? "일정이 없습니다." : "일정을 조회했습니다.", "listed");
            result.put("date", text(c, "search_date")); return result;
        }
        if (!Set.of("UPDATE", "DELETE").contains(action)) throw new IllegalArgumentException("허용되지 않은 일정 작업입니다.");
        Long target;
        Integer index = integer(c, "target_index");
        if (index != null) {
            if (index < 1 || index > s.candidates.size()) throw new IllegalArgumentException("실제 검색 후보의 순번을 선택해 주세요.");
            target = s.candidates.get(index - 1);
        } else if (Boolean.TRUE.equals(c.get("use_selected"))) {
            if (s.selected == null) return reply("question", "선택한 일정이 없습니다. 날짜와 제목으로 먼저 찾아 주세요.");
            target = s.selected;
        } else {
            if (text(c, "search_date") == null) return reply("question", "대상 일정을 찾을 날짜를 알려 주세요.");
            s.candidates = search(member, c); s.selected = null;
            if (s.candidates.isEmpty()) { s.pending.clear(); return reply("question", "해당 날짜와 제목의 일정이 없습니다."); }
            if (s.candidates.size() > 1) return candidateReply(member, s, "후보가 여러 개입니다. 순번을 말하거나 선택 버튼을 눌러 주세요.", "selection");
            target = s.candidates.getFirst();
        }
        var detail = schedules.getScheduleDetail(member, target); // existing ownership check
        if (Boolean.TRUE.equals(detail.getIsRecurring()) || detail.getEndDate() != null)
            return reply("question", "반복·기간 일정의 수정과 삭제는 지원하지 않습니다. 원본을 변경하지 않았습니다.");
        s.selected = target;
        // Remember the resolved server target while asking for missing update fields.
        s.pending.remove("target_index"); s.pending.put("use_selected", true);
        if (action.equals("DELETE")) {
            s.confirmation = UUID.randomUUID().toString(); s.deleteId = target;
            s.snapshot = write(detail); s.confirmUntil = Instant.now().plusSeconds(300);
            Map<String, Object> result = reply("confirmation", "아래 일정을 삭제할까요? 5분 안에 삭제 확인 버튼을 눌러 주세요.");
            result.put("confirmation_token", s.confirmation); result.put("target", summary(detail, 1));
            result.put("date", detail.getDate()); return result;
        }
        Map<String, Object> patch = new LinkedHashMap<>();
        for (String field : List.of("title", "date", "location", "memo")) if (c.containsKey(field)) patch.put(field, c.get(field));
        Integer shift = integer(c, "shift_minutes");
        if (shift != null) {
            if (c.containsKey("start_time") || c.containsKey("end_time") || c.containsKey("date") || c.containsKey("duration_minutes"))
                throw new IllegalArgumentException("시간 이동과 시각 지정은 한 번에 하나씩 요청해 주세요.");
            if (detail.getStartTime() == null || detail.getEndTime() == null) return reply("question", "시간이 없는 일정입니다. 시작과 종료 시각을 알려 주세요.");
            LocalDateTime start = LocalDate.parse(detail.getDate()).atTime(LocalTime.parse(detail.getStartTime())).plusMinutes(shift);
            LocalDateTime end = LocalDate.parse(detail.getDate()).atTime(LocalTime.parse(detail.getEndTime())).plusMinutes(shift);
            if (!start.toLocalDate().equals(end.toLocalDate())) throw new IllegalArgumentException("날짜를 넘기는 일정은 지원하지 않습니다.");
            patch.put("date", start.toLocalDate().toString()); patch.put("start_time", start.toLocalTime().toString()); patch.put("end_time", end.toLocalTime().toString());
        } else if (c.containsKey("start_time") || c.containsKey("end_time") || c.containsKey("duration_minutes")) {
            if (!c.containsKey("start_time") || (!c.containsKey("end_time") && !c.containsKey("duration_minutes")))
                return reply("question", "시작과 종료 시각(또는 소요시간)을 함께 알려 주세요. 기존 길이를 유지하려면 '한 시간 미뤄줘'처럼 요청해 주세요.");
            patch.put("start_time", text(c, "start_time")); patch.put("end_time", endTime(c));
        }
        if (patch.isEmpty()) return reply("question", "어떤 내용을 바꿀까요? 장소, 제목 또는 시작·종료 시각을 알려 주세요.");
        ScheduleUpdateRequest request = convert(patch, ScheduleUpdateRequest.class); check(request);
        var updated = schedules.updateSchedule(member, target, request);
        s.pending.clear(); s.candidates = new ArrayList<>(List.of(target));
        return done("일정을 수정했습니다.", updated.getDate());
    }

    private Map<String, Object> recommend(Long member, Session s, Map<String, Object> c) {
        String dateText = Optional.ofNullable(text(c, "date")).orElse(text(c, "search_date"));
        if (dateText == null) return reply("question", "어느 날짜로 추천해 드릴까요?");
        LocalDate date = LocalDate.parse(dateText);
        s.suggestions.clear(); s.recommendationIds.clear(); s.candidates.clear(); s.selected = null;
        String explanation;
        if (text(c, "title") != null) {
            Integer minutes = integer(c, "duration_minutes");
            if (minutes == null) return reply("question", "얼마 동안 할 예정인가요? 소요시간을 알려 주시면 기존 추천 로직으로 빈 시간을 찾아드릴게요.");
            var slots = recommendations.previewTaskTimes(member, date, minutes,
                    text(c, "start_time") == null ? null : LocalTime.parse(text(c, "start_time")),
                    text(c, "end_time") == null ? null : LocalTime.parse(text(c, "end_time")));
            for (var slot : slots) {
                var candidate = new LinkedHashMap<String, Object>();
                candidate.put("index", s.suggestions.size() + 1); candidate.put("title", text(c, "title"));
                candidate.put("date", date.toString()); candidate.put("start_time", slot.start().toString());
                candidate.put("end_time", slot.end().toString()); candidate.put("location", text(c, "location"));
                candidate.put("reason", "기존 일정·반복 일정과 앞뒤 15분 여유, 설정된 수면·추천 제외 시간대를 반영한 " + minutes + "분의 빈 시간입니다.");
                s.suggestions.add(candidate);
            }
            explanation = "기존 큐 카드 시간 추천과 같은 기준으로 가능한 시간을 찾았습니다. 시간순 후보이며, 아직 일정에 추가하지 않았어요. 수면·제외 시간은 저장된 설정이 있을 때 반영합니다.";
        } else {
            var response = recommendations.getConditionRecommendations(member, date);
            for (var item : response.recommendations()) {
                var titles = item.title() == null
                        ? Optional.ofNullable(item.recoveryMeans()).orElse(List.of()) : List.of(item.title());
                if (LocalTime.MIDNIGHT.equals(item.endTime())) continue;
                for (String title : titles) {
                    var candidate = new LinkedHashMap<String, Object>();
                    candidate.put("index", s.suggestions.size() + 1); candidate.put("title", title);
                    candidate.put("date", date.toString()); candidate.put("start_time", item.startTime().toString());
                    candidate.put("end_time", item.endTime().toString()); candidate.put("location", null);
                    if (item.title() == null) candidate.put("recovery_mean", title);
                    candidate.put("reason", String.join(" ", Optional.ofNullable(item.suitabilityMessage()).orElse(""),
                            Optional.ofNullable(item.timeMarginMessage()).orElse("")));
                    s.suggestions.add(candidate); s.recommendationIds.add(item.recommendId());
                }
            }
            explanation = "기존 컨디션·큐 카드 추천으로 찾은 일정입니다. 선택하면 큐 카드는 해당 시간의 일정으로 전환하고, 회복 수단은 새 일정으로 추가합니다.";
            if (s.suggestions.isEmpty()) {
                s.pending.clear();
                return reply("question", "추천할 큐 카드가 없거나 적합한 빈 시간이 없습니다. 새 할 일의 제목·날짜·소요시간을 알려 주시면 가능한 시간을 찾아드릴게요.");
            }
        }
        var result = reply(s.suggestions.isEmpty() ? "question" : "recommended",
                s.suggestions.isEmpty() ? "설정된 조건과 소요시간에 맞는 빈 시간이 없습니다. 가능한 시간 범위나 날짜·소요시간을 바꿔 주세요." : explanation);
        result.put("date", date.toString()); result.put("candidates", new ArrayList<>(s.suggestions));
        s.suggestedUntil = Instant.now().plusSeconds(300);
        // Keep the original task so a later duration/date correction can use CONTINUE.
        return result;
    }

    private Map<String, Object> acceptRecommendation(Long member, Session s, Map<String, Object> c) {
        Integer index = integer(c, "target_index");
        if (index == null || index < 1 || index > s.suggestions.size() || s.suggestedUntil == null
                || s.suggestedUntil.isBefore(Instant.now()))
            return reply("question", "현재 대화에서 추천을 다시 받은 뒤 추천 시간의 순번을 선택해 주세요.");
        var candidate = s.suggestions.get(index - 1);
        String date = (String) candidate.get("date");
        int minutes = (int) Duration.between(LocalTime.parse((String) candidate.get("start_time")),
                LocalTime.parse((String) candidate.get("end_time"))).toMinutes();
        if (minutes <= 0 || recommendations.previewTaskTimes(member, LocalDate.parse(date), minutes,
                LocalTime.parse((String) candidate.get("start_time")), LocalTime.parse((String) candidate.get("end_time"))).isEmpty())
            return reply("question", "추천 이후 일정 또는 설정이 바뀌었습니다. 다시 추천받아 주세요.");
        if (!s.recommendationIds.isEmpty()) {
            var accepted = recommendations.accept(member, s.recommendationIds.get(index - 1), false,
                    (String) candidate.get("recovery_mean"));
            s.selected = accepted.scheduleId();
        } else {
            var fields = new LinkedHashMap<String, Object>();
            for (String key : List.of("title", "date", "start_time", "end_time", "location"))
                if (candidate.get(key) != null) fields.put(key, candidate.get(key));
            if (s.pending.get("memo") != null) fields.put("memo", s.pending.get("memo"));
            fields.put("condition_tag", "DAILY_TASK"); fields.put("is_remind_on", false);
            var request = convert(fields, ScheduleCreateRequest.class); check(request);
            s.selected = schedules.createSchedule(member, request).getScheduleId();
        }
        s.candidates = new ArrayList<>(List.of(s.selected)); s.pending.clear();
        s.suggestions.clear(); s.recommendationIds.clear();
        return done("선택한 추천 시간에 일정을 반영했습니다.", date);
    }

    private Map<String, Object> create(Long member, Session s, Map<String, Object> c) {
        if (text(c, "title") == null) return reply("question", "일정 제목을 알려 주세요.");
        if (text(c, "date") == null) return reply("question", "일정 날짜를 알려 주세요.");
        if (text(c, "start_time") == null) return reply("question", "시작 시각을 오전/오후와 함께 알려 주세요.");
        if (text(c, "end_time") == null && integer(c, "duration_minutes") == null)
            return reply("question", "얼마 동안 진행하나요? 소요시간 또는 종료 시각을 알려 주세요.");
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String name : List.of("title", "date", "start_time", "location", "memo")) if (c.containsKey(name)) fields.put(name, c.get(name));
        fields.put("end_time", endTime(c)); fields.put("condition_tag", "DAILY_TASK"); fields.put("is_remind_on", false);
        ScheduleCreateRequest request = convert(fields, ScheduleCreateRequest.class); check(request);
        var created = schedules.createSchedule(member, request);
        s.selected = created.getScheduleId(); s.candidates = new ArrayList<>(List.of(s.selected)); s.pending.clear();
        return done("일정을 추가했습니다.", created.getDate());
    }
    private String endTime(Map<String, Object> c) {
        LocalTime start = LocalTime.parse(text(c, "start_time"));
        Integer duration = integer(c, "duration_minutes");
        if (text(c, "end_time") != null) {
            LocalTime end = LocalTime.parse(text(c, "end_time"));
            if (duration != null && Duration.between(start, end).toMinutes() != duration) throw new IllegalArgumentException("종료 시각과 소요시간이 일치하지 않습니다.");
            return end.toString();
        }
        if (duration == null || duration <= 0 || start.toSecondOfDay() + duration * 60L >= 86400)
            throw new IllegalArgumentException("소요시간은 양수이며 같은 날짜 안에 종료해야 합니다.");
        return start.plusMinutes(duration).toString();
    }
    private List<Long> search(Long member, Map<String, Object> c) {
        LocalDate date = LocalDate.parse(text(c, "search_date"));
        String keyword = Optional.ofNullable(text(c, "keyword")).orElse("").toLowerCase(Locale.ROOT);
        return new ArrayList<>(schedules.getSchedulesByDate(member, date).stream().filter(x -> x.getTitle().toLowerCase(Locale.ROOT).contains(keyword))
                .sorted(Comparator.comparing(x -> Optional.ofNullable(x.getStartTime()).orElse("")))
                .map(x -> x.getScheduleId()).distinct().toList());
    }
    private Map<String, Object> confirm(Long member, Session s, String token) {
        if (s.confirmation == null || !s.confirmation.equals(token) || s.confirmUntil.isBefore(Instant.now()))
            throw new IllegalArgumentException("유효한 삭제 확인이 없습니다. 같은 사용자·세션에서 삭제를 다시 요청해 주세요.");
        var detail = schedules.getScheduleDetail(member, s.deleteId);
        if (Boolean.TRUE.equals(detail.getIsRecurring()) || detail.getEndDate() != null || !write(detail).equals(s.snapshot))
            throw new IllegalArgumentException("대상 일정이 변경되었습니다. 내용을 확인하고 삭제를 다시 요청해 주세요.");
        schedules.deleteSchedule(member, s.deleteId);
        s.confirmation = null; s.selected = null; s.pending.clear(); s.candidates.clear();
        return done("일정을 삭제했습니다.", detail.getDate());
    }
    private Map<String, Object> candidateReply(Long member, Session s, String message, String status) {
        var result = reply(status, message); List<Object> candidates = new ArrayList<>();
        for (int i = 0; i < s.candidates.size(); i++) candidates.add(summary(schedules.getScheduleDetail(member, s.candidates.get(i)), i + 1));
        result.put("candidates", candidates);
        if (!candidates.isEmpty()) result.put("date", schedules.getScheduleDetail(member, s.candidates.getFirst()).getDate());
        return result;
    }
    private Map<String, Object> summary(ScheduleDetailResponse d, int index) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("index", index); value.put("title", d.getTitle()); value.put("date", d.getDate());
        value.put("start_time", d.getStartTime()); value.put("end_time", d.getEndTime()); value.put("location", d.getLocation());
        value.put("is_recurring", d.getIsRecurring()); return value;
    }
    private Map<String, Object> validate(Map<String, Object> raw) {
        if (raw == null || !FIELDS.containsAll(raw.keySet()) || !(raw.get("action") instanceof String action)
                || !Set.of("CREATE", "LIST", "UPDATE", "DELETE", "RECOMMEND", "ACCEPT_RECOMMENDATION", "CONTINUE", "CLARIFY", "UNSUPPORTED").contains(action))
            throw new IllegalArgumentException("모델이 허용되지 않은 함수 인자를 보냈습니다.");
        Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (v == null) return;
            if (Set.of("duration_minutes", "shift_minutes", "target_index").contains(k)) {
                if (!(v instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() != n.intValue() || Math.abs(n.longValue()) > 10080)
                    throw new IllegalArgumentException("정수 함수 인자가 잘못되었습니다.");
                result.put(k, nInt(v));
            } else if (k.equals("use_selected")) {
                if (!(v instanceof Boolean)) throw new IllegalArgumentException("선택 인자가 잘못되었습니다.");
                result.put(k, v);
            } else {
                if (!(v instanceof String str) || str.isBlank() || str.length() > 2000) throw new IllegalArgumentException("문자열 함수 인자가 잘못되었습니다.");
                if (k.equals("date") || k.equals("search_date")) LocalDate.parse(str);
                if (k.equals("start_time") || k.equals("end_time")) LocalTime.parse(str);
                if (k.equals("title") && str.length() > 100) throw new IllegalArgumentException("제목은 100자 이하여야 합니다.");
                if (k.equals("resume_action") && !Set.of("CREATE", "LIST", "UPDATE", "DELETE", "RECOMMEND").contains(str)) throw new IllegalArgumentException("이어갈 작업이 잘못되었습니다.");
                result.put(k, str);
            }
        });
        return result;
    }
    private int nInt(Object v) { return ((Number) v).intValue(); }
    private String text(Map<String, Object> c, String name) { return (String)c.get(name); }
    private Integer integer(Map<String, Object> c, String name) { return (Integer)c.get(name); }
    private void check(Object request) {
        var errors = validator.validate(request);
        if (!errors.isEmpty()) throw new IllegalArgumentException(errors.iterator().next().getMessage());
    }
    private <T> T convert(Map<String, Object> fields, Class<T> type) { return json.convertValue(fields, type); }
    private String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException("대화 저장에 실패했습니다.", e); } }
    @SuppressWarnings("unchecked") private Map<String, Object> read(String value) { try { return json.readValue(value, Map.class); } catch (Exception e) { throw new IllegalStateException("실행 기록을 읽을 수 없습니다.", e); } }
    private String hash(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
    private Map<String, Object> reply(String status, String message) { return new LinkedHashMap<>(Map.of("status", status, "message", message)); }
    private Map<String, Object> done(String message, String date) { var result = reply("done", message); result.put("date", date); return result; }
}
