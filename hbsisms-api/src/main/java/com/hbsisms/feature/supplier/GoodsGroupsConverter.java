package com.hbsisms.feature.supplier;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Lưu nhóm hàng của nhà cung cấp vào một cột chữ: "COLD,TRAY" (theo thứ tự cố định); trống = null. */
@Converter
public class GoodsGroupsConverter implements AttributeConverter<Set<GoodsGroup>, String> {

    @Override
    public String convertToDatabaseColumn(Set<GoodsGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return null;
        }
        return EnumSet.copyOf(groups).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    @Override
    public Set<GoodsGroup> convertToEntityAttribute(String value) {
        EnumSet<GoodsGroup> result = EnumSet.noneOf(GoodsGroup.class);
        if (value == null || value.isBlank()) {
            return result;
        }
        Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(s -> Arrays.stream(GoodsGroup.values()).filter(g -> g.name().equals(s)).findFirst().ifPresent(result::add));
        return result;
    }
}
