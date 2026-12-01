package dev.yabai.ocr.core.dict

import com.google.gson.JsonParser

/**
 * Jitendex's real entry for 呼ばれる, trimmed to two senses: the shape a card's meaning comes from.
 *
 * The markup keeps part of speech, definition, note, example sentence and its translation inside the
 * same list item. Two tests read it from here — `GlossaryRendererTest` for the text the panel draws
 * and `AnkiNoteTest` for the text a card carries — so neither can drift from the other, and both use
 * the dictionary's own structure instead of a shape invented for the test.
 */
internal object JitendexSample {

    /** The glossary array as the dictionary ships it. */
    val GLOSSARY: String =
        """
        [
          {"type":"structured-content","content":[
            {"tag":"ul","lang":"ja","data":{"content":"sense-groups"},"content":
              {"tag":"li","data":{"content":"sense-group"},"content":[
                {"tag":"span","data":{"class":"tag","code":"v1","content":"part-of-speech-info"},"content":"1-dan"},
                {"tag":"span","data":{"class":"tag","code":"vi","content":"part-of-speech-info"},"content":"intransitive"},
                {"tag":"ol","content":[
                  {"tag":"li","data":{"content":"sense"},"content":[
                    {"tag":"ul","data":{"content":"glossary"},"content":{"tag":"li","content":"to be called out"}},
                    {"tag":"div","data":{"content":"extra-info"},"content":[
                      {"tag":"div","data":{"class":"extra-box","content":"sense-note"},"content":[
                        {"tag":"div","data":{"class":"extra-label","content":"sense-note-label"},"content":"Note"},
                        {"tag":"div","data":{"class":"extra-content","content":"sense-note-content"},"content":"passive form of 呼ぶ"}
                      ]},
                      {"tag":"div","content":{"tag":"div","data":{"class":"extra-box","content":"example-sentence"},"content":[
                        {"tag":"div","data":{"content":"example-sentence-a"},"content":
                          {"tag":"span","lang":"ja","content":["私の名前が暗闇の中で二度",{"tag":"span","data":{"content":"example-keyword"},"content":"呼ばれる"},"のが聞こえた。"]}},
                        {"tag":"div","data":{"content":"example-sentence-b"},"content":[
                          {"tag":"span","lang":"en","content":"I heard my name called twice in the dark."},
                          {"tag":"span","data":{"content":"attribution-footnote"},"content":"[1]"}
                        ]}
                      ]}}
                    ]}
                  ]},
                  {"tag":"li","data":{"content":"sense"},"content":[
                    {"tag":"ul","data":{"content":"glossary"},"content":[
                      {"tag":"li","content":"to be called (a name)"},
                      {"tag":"li","content":"to be referred to as"}
                    ]}
                  ]}
                ]}
              ]}
            }
          ]}
        ]
    """.trimIndent()

    /** What the compiler stores for that entry: the definition the panel draws and a card carries. */
    val DEFINITION: String by lazy {
        GlossaryRenderer.renderDefinition(
            GlossaryRenderer.renderGlossary(JsonParser.parseString(GLOSSARY).asJsonArray).blocks,
        )
    }
}
