package com.dumate.agentscope.agent;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public record TraceStep(
        String time,
        String stage,
        String detail
) {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static TraceStep of(String stage, String detail) {
        return new TraceStep(LocalTime.now().format(FMT), stage, detail);
    }
}
