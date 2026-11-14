package com.unplan.unplanserver.demo;

import java.util.Map;

/** Model output is an untrusted proposal; it never receives executable schedule IDs. */
public interface ChatModel {
    Map<String, Object> interpret(String context);
}
