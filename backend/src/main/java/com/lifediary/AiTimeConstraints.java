package com.lifediary;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative checks for explicit Korean week/day and 24-hour ranges; never guess missing times. */
final class AiTimeConstraints {
    private static final Pattern DAY=Pattern.compile("(이번|다음)\\s*주\\s*([월화수목금토일])요일");
    private static final Pattern HOURS=Pattern.compile("(?<![0-9])(\\d{1,2})\\s*(?:시)?\\s*[-~–]\\s*(\\d{1,2})\\s*시");
    final LocalDate date;
    final LocalTime start, end;
    boolean dateOnly;
    private AiTimeConstraints(LocalDate date,LocalTime start,LocalTime end) {this.date=date;this.start=start;this.end=end;}
    static AiTimeConstraints from(String message,LocalDate today) {
        var day=DAY.matcher(message);LocalDate date=null;
        if(day.find()) {
            date=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .plusWeeks(day.group(1).equals("다음")?1:0).plusDays("월화수목금토일".indexOf(day.group(2)));
            if(day.find()) date=null; // Multiple targets need clarification rather than a guess.
        }
        if(date==null) {
            var explicit=Pattern.compile("(?<![0-9])(?:(\\d{4})[년/.-]\\s*)?(\\d{1,2})[월/.-]\\s*(\\d{1,2})(?:일)?(?![0-9])").matcher(message);
            if(explicit.find()) {
                try {date=LocalDate.of(explicit.group(1)==null?today.getYear():Integer.parseInt(explicit.group(1)),Integer.parseInt(explicit.group(2)),Integer.parseInt(explicit.group(3)));}
                catch(DateTimeException e){throw new IllegalArgumentException("유효하지 않은 날짜입니다.");}
                if(explicit.find()) date=null;
            } else if(message.contains("모레")) date=today.plusDays(2);
            else if(message.contains("내일")) date=today.plusDays(1);
            else if(message.contains("오늘")) date=today;
        }
        LocalTime start=null,end=null;var hours=HOURS.matcher(message);
        if(!message.contains("오전")&&!message.contains("오후")&&hours.find()) {
            int a=Integer.parseInt(hours.group(1)),b=Integer.parseInt(hours.group(2));
            if(a<24&&b<24&&b>a) {start=LocalTime.of(a,0);end=LocalTime.of(b,0);}
            if(hours.find()) {start=null;end=null;}
        }
        var range=Pattern.compile("(오전|오후)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*시?\\s*(?:부터|[-~–])\\s*(오전|오후)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*시(?:까지)?").matcher(message);
        if(range.find()) {
            try {
                String a=range.group(1),b=range.group(4)==null?a:range.group(4);
                int h1=Integer.parseInt(range.group(2)),h2=Integer.parseInt(range.group(5));
                if(a!=null) {if(h1<1||h1>12)throw new DateTimeException("hour");h1=h1%12+(a.equals("오후")?12:0);}
                if(b!=null) {if(h2<1||h2>12)throw new DateTimeException("hour");h2=h2%12+(b.equals("오후")?12:0);}
                start=LocalTime.of(h1,range.group(3)==null?0:Integer.parseInt(range.group(3)));
                end=LocalTime.of(h2,range.group(6)==null?0:Integer.parseInt(range.group(6)));
                if(range.find()){start=null;end=null;}
            }catch(DateTimeException e){throw new IllegalArgumentException("시각을 확인하세요.");}
        }
        var result=new AiTimeConstraints(date,start,end);
        result.dateOnly=message.matches("(?s).*(시간|시각)\\s*(은|는)?\\s*(미정|미지정|정하지|없).* ".strip()) || (message.contains("까지") && start==null && !message.matches("(?s).*\\d\\s*시.*"));
        return result;
    }
    Map<String,Object> hints() {
        var hints=new LinkedHashMap<String,Object>();
        if(date!=null) hints.put("explicitDate",date.toString());
        if(start!=null) {hints.put("explicitStartTime",start.toString());hints.put("explicitEndTime",end.toString());}
        return hints;
    }
    void applyExplicitRange(com.fasterxml.jackson.databind.node.ObjectNode input) {
        if(date!=null) input.put("date",date.toString());
        if(dateOnly) {input.putNull("startLocal");input.putNull("endLocal");return;}
        // These values come from the user's unambiguous words, never from a model guess.
        if(date!=null&&start!=null) {
            input.put("date",date.toString());
            input.put("startLocal",date.atTime(start).toString());
            input.put("endLocal",(end.isAfter(start)?date:date.plusDays(1)).atTime(end).toString());
        }
        for(var key:List.of("startLocal","endLocal")) {
            var value=input.path(key).asText("");
            if(value.matches("\\d{2}:\\d{2}(:\\d{2})?")) {
                var day=LocalDate.parse(input.path("date").asText());
                input.put(key,day.atTime(LocalTime.parse(value)).toString());
            }
        }
    }
    void validate(AiController.LocalInput input) {
        if(date!=null&&!date.equals(input.date())) throw new IllegalArgumentException("Requested date mismatch");
        if(start!=null&&(input.startLocal()==null||input.endLocal()==null||!start.equals(input.startLocal().toLocalTime())||!end.equals(input.endLocal().toLocalTime())))
            throw new IllegalArgumentException("Requested time mismatch");
    }
}
