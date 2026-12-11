package com.hbsisms.feature.goong.dto;

/** Một dòng gợi ý từ Goong Place Autocomplete. */
public record GeoPlaceSuggestionResponse(
        String placeId, String description, String mainText, String secondaryText) {}
