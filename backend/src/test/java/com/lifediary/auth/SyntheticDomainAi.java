package com.lifediary.auth;

import com.lifediary.AiGateway;
import java.util.List;

/** Deterministic fixture; never packaged in production. NOT a real model or quality test. */
public final class SyntheticDomainAi implements AiGateway {
    @Override public String complete(List<Turn> turns, Format format) {
        if(format==Format.DIARY) return "{\"title\":\"Synthetic\",\"content\":\"\",\"mood\":null}";
        if(format==Format.CHAT) return "{\"reply\":\"Synthetic QA fixture\",\"proposal\":{\"action\":\"CREATE\",\"input\":{\"title\":\"Synthetic event\",\"date\":\"2099-12-01\",\"category\":\"OTHER\",\"status\":\"UPCOMING\",\"notificationEnabled\":false}}}";
        return "{\"reply\":\"Synthetic QA fixture - no real model invoked.\",\"proposal\":null}";
    }
}