package com.dramaai.async;

import java.util.UUID;

record TaskMessage(String taskId, int index) {
    String key() {
        return taskId + ":" + index;
    }

    static TaskMessage parse(String body) {
        String[] fields = body.split(":", -1);
        if (fields.length != 2) {
            throw new IllegalArgumentException("Expected task ID and step index");
        }
        String id = UUID.fromString(fields[0]).toString();
        int index = Integer.parseInt(fields[1]);
        if (!id.equals(fields[0]) || index < 0) {
            throw new IllegalArgumentException("Invalid task message");
        }
        return new TaskMessage(id, index);
    }
}
