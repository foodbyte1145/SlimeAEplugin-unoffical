package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 翻页按钮页码显示格式，对齐 NetworksExpansion NTW_GRID 的「页 x / y」。 */
class PageLabelTest {

    @Test
    void pageLabelIsOneIndexedAndColored() {
        assertEquals("§7页 §a1 / 1", PageLabel.format(0, 0));
        assertEquals("§7页 §a3 / 12", PageLabel.format(2, 11));
    }
}
