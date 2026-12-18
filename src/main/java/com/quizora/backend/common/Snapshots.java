package com.quizora.backend.common;

import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class Snapshots {
    private final ObjectMapper mapper;

    public Snapshots(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    public <T> T read(String data, Class<T> type) {
        return mapper.readValue(data, type);
    }
}
