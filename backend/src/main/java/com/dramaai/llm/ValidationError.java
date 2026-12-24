package com.dramaai.llm;

public record ValidationError(Integer shotIndex, String field, String reason) {
}
