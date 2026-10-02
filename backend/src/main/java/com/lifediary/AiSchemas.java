package com.lifediary;

/** Schemas are supplied to the local model, not just described in a prompt. */
final class AiSchemas {
    static final String TALK = """
        {"type":"object","additionalProperties":false,
         "properties":{"reply":{"type":"string","minLength":1}},"required":["reply"]}
        """;
    static final String CHAT = """
        {
          "type":"object","additionalProperties":false,
          "properties":{
            "reply":{"type":"string","minLength":1},
            "proposal":{
              "type":["object","null"],"additionalProperties":false,
              "properties":{
                "action":{"type":"string","enum":["CREATE","UPDATE","DELETE"]},
                "eventId":{"type":["integer","null"]},
                "input":{
                  "type":["object","null"],"additionalProperties":false,
                  "properties":{
                    "title":{"type":"string"},
                    "date":{"type":"string"},
                    "startLocal":{"type":["string","null"]},
                    "endLocal":{"type":["string","null"]},
                    "location":{"type":"string"},
                    "memo":{"type":"string"},
                    "category":{"type":"string","enum":["SCHOOL","WORK","APPOINTMENT","EXERCISE","PERSONAL","OTHER"]},
                    "status":{"type":"string","enum":["UPCOMING","IN_PROGRESS","COMPLETED","CANCELED"]},
                    "notificationEnabled":{"type":"boolean"}
                  },
                  "required":["title","date","startLocal","endLocal","location","memo","category","status","notificationEnabled"]
                }
              },
              "required":["action","eventId","input"]
            }
          },
          "required":["reply","proposal"]
        }
        """;
    static final String DIARY = """
        {"type":"object","additionalProperties":false,
         "properties":{"title":{"type":"string","minLength":1},"content":{"type":"string","minLength":1},
          "mood":{"type":["string","null"],"enum":["POSITIVE","NEUTRAL","NEGATIVE",null]}},
         "required":["title","content","mood"]}
        """;
}
