package com.mira.tags.util;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TextTest {
    @Test void preservesFullRgbAndBold() {
        String rendered=Text.section("&x&e&a&e&a&6&a&lG&x&d&5&d&5&8&0&la&r");
        assertTrue(rendered.contains("§x§e§a§e§a§6§a§lG"));
        assertTrue(rendered.contains("§x§d§5§d§5§8§0§la"));
        assertFalse(rendered.contains("&"));
    }
    @Test void legacyFormattingStillWorks() {
        assertEquals(" §a[GG]",Text.section(" &a[GG]"));
    }
}
