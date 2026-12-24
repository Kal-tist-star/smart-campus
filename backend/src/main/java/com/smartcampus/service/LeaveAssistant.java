package com.smartcampus.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** 模型只摘录学生原话。日期、适用范围、审批人和办理状态由业务服务确定。 */
@Service
public class LeaveAssistant {
    private final LeaveImpactService service;
    private final RestClient local;
    private final ObjectMapper json;
    private final String model;
    private static final Pattern DAYS = Pattern.compile("(下周|本周|这周)([一二三四五六日天])(?:到|至|[-~])(?:周)?([一二三四五六日天])");
    private static final Pattern ISO = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})\\s*(?:到|至|~)\\s*(\\d{4}-\\d{2}-\\d{2})");

    public LeaveAssistant(LeaveImpactService service, @Qualifier("ollamaRestClient") RestClient client,
                          ObjectMapper json, @Value("${ollama.model}") String model) {
        this.service=service;
        this.json=json;
        this.model=model;
        var factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(12000);
        this.local=client.mutate().requestFactory(factory).build();
    }

    static boolean matches(String q) {
        return !q.matches(".*(?:审批流程|请假制度|请假政策|请假规定|请假规则|请假条件|请假记录|申请进度|申请状态).*")
                && q.matches("(?s).*(住院|病假|请假|请.{0,6}天假|缓考|无法到校|不能到校|缺考).*");
    }

    static LocalDate[] dates(String question, LocalDate today) {
        String q=question.replace("周天","周日");
        var iso=ISO.matcher(question);
        var days=DAYS.matcher(q);
        try {
            if (question.matches(".*(?:可能|大概|或者|也许|不确定|下下周).*")) return null;
            if (iso.find()) {
                LocalDate[] result={LocalDate.parse(iso.group(1)),LocalDate.parse(iso.group(2))};
                return iso.find() ? null : result;
            }
            if (days.find()) {
                LocalDate monday=today.with(DayOfWeek.MONDAY).plusWeeks(days.group(1).equals("下周") ? 1 : 0);
                LocalDate[] result={monday.plusDays("一二三四五六日".indexOf(days.group(2))),
                        monday.plusDays("一二三四五六日".indexOf(days.group(3)))};
                return days.find() ? null : result;
            }
            var duration=Pattern.compile("(今天|明天|后天)(?:起|想|要)?请([一二两三四五六七1-7])天假").matcher(question);
            if (duration.find()) {
                LocalDate from=today.plusDays(List.of("今天","明天","后天").indexOf(duration.group(1)));
                String n=duration.group(2).replace("两","二");
                return new LocalDate[]{from,from.plusDays(Math.max("一二三四五六七".indexOf(n),"1234567".indexOf(n)))};
            }
        } catch (DateTimeException ignored) { return null; }
        return null;
    }

    Map<String,Object> card(String user, String question) {
        Map<String,Object> card=new LinkedHashMap<>();
        card.put("cardType","leave_impact");
        card.put("provider","local");
        LocalDate[] range=dates(question,LocalDate.now(ExamService.SCHOOL));
        if (range==null || range[0].isBefore(LocalDate.now(ExamService.SCHOOL)) || range[1].isBefore(range[0])
                || range[1].isAfter(range[0].plusDays(29))) {
            card.put("summary","请先确认起止日期和原因。按整日计算，首尾都计入。只办缓考可直接打开考试日历。");
            return card;
        }
        String reason="";
        try {
            var body=Map.of("model",model,"stream",false,"think",false,"format","json",
                    "options",Map.of("temperature",0,"num_predict",80),
                    "messages",List.of(Map.of("role","system","content",
                            "从学生原句摘录请假原因，不含日期和请求，必须是连续原文。仅输出 JSON，字段 reason。无原因填空字符串。"),
                            Map.of("role","user","content",question)));
            JsonNode answer=local.post().uri("/api/chat").body(body).retrieve().body(JsonNode.class);
            card.put("provider","ollama");
            card.put("model",model);
            String quote=json.readTree(answer.path("message").path("content").asText()).path("reason").asText("").trim();
            if (quote.length()<=80 && question.contains(quote)) {
                reason=ISO.matcher(DAYS.matcher(quote).replaceAll("")).replaceAll("").trim();
            }
        } catch (Exception unavailable) {
            card.put("offline",true);
        }
        if (reason.isBlank() && question.contains("住院")) reason="住院";
        card.put("reason",reason);
        card.put("startDate",range[0].toString());
        card.put("endDate",range[1].toString());
        card.put("impact",service.impact(user,range[0],range[1]));
        card.put("summary","请分别核对缺课和考试安排。请假不会自动办理缓考，两项都需要你单独确认。");
        return card;
    }
}
