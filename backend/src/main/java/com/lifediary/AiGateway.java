package com.lifediary;
import java.util.*;
public interface AiGateway {
    record Turn(String role, String content) {}
    enum Format { TALK, CHAT, DIARY }
    String complete(List<Turn> messages, Format format);
}
