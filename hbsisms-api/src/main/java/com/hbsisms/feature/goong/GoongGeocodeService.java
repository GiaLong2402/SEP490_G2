package com.hbsisms.feature.goong;

import com.fasterxml.jackson.databind.JsonNode;
import com.hbsisms.feature.goong.dto.GeoPlaceDetailResponse;
import com.hbsisms.feature.goong.dto.GeoPlaceSuggestionResponse;
import com.hbsisms.feature.goong.dto.GeoReverseResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Goong Geocode V2 — forward ({@code address}) and reverse ({@code latlng}).
 *
 * @see <a href="https://help.goong.io/kb/rest-api-v2/geocode-rest-api-v2/geocode-v2/">Goong Geocode V2</a>
 */
@Service
public class GoongGeocodeService {

    private static final Logger log = LoggerFactory.getLogger(GoongGeocodeService.class);

    private final GoongProperties properties;
    private final RestClient goongRestClient;

    public GoongGeocodeService(
            GoongProperties properties, @Qualifier("goongRestClient") RestClient goongRestClient) {
        this.properties = properties;
        this.goongRestClient = goongRestClient;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    public GeoPoint shopLocation() {
        // Fallback = ĐH FPT Hòa Lạc (cùng SHOP_* trong .env).
        BigDecimal lat = properties.shopLatitude() != null
                ? properties.shopLatitude()
                : new BigDecimal("21.012728");
        BigDecimal lng = properties.shopLongitude() != null
                ? properties.shopLongitude()
                : new BigDecimal("105.525905");
        return new GeoPoint(lat, lng);
    }

    public BigDecimal deliveryRadiusKm() {
        return properties.deliveryRadiusKm() != null
                ? properties.deliveryRadiusKm()
                : BigDecimal.valueOf(8);
    }

    /**
     * Quãng đường thật shop → điểm (Goong Direction). Lỗi / tắt API → chim bay + {@code estimated}.
     *
     * @see <a href="https://docs.goong.io/rest/direction/">Goong Direction</a>
     */
    public DistanceResult distanceTo(GeoPoint destination) {
        if (destination == null || destination.latitude() == null || destination.longitude() == null) {
            return null;
        }
        GeoPoint shop = shopLocation();
        Optional<BigDecimal> road = roadDistanceKm(shop, destination);
        if (road.isPresent()) {
            return new DistanceResult(road.get(), false);
        }
        BigDecimal air = GeoDistance.kmBetween(shop, destination);
        return air == null ? null : new DistanceResult(air, true);
    }

    /** Best-effort Direction API; empty khi tắt / lỗi. */
    public Optional<BigDecimal> roadDistanceKm(GeoPoint origin, GeoPoint destination) {
        if (!enabled() || origin == null || destination == null) {
            return Optional.empty();
        }
        if (origin.latitude() == null
                || origin.longitude() == null
                || destination.latitude() == null
                || destination.longitude() == null) {
            return Optional.empty();
        }
        String originStr = origin.latitude().toPlainString() + "," + origin.longitude().toPlainString();
        String destStr =
                destination.latitude().toPlainString() + "," + destination.longitude().toPlainString();
        try {
            JsonNode root = goongRestClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/Direction")
                            .queryParam("origin", originStr)
                            .queryParam("destination", destStr)
                            .queryParam("vehicle", "car")
                            .queryParam("api_key", properties.apiKey().trim())
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
            if (root == null) {
                return Optional.empty();
            }
            // Goong có thể trả routes[] hoặc geocoded_waypoints + routes
            JsonNode routes = root.get("routes");
            if (routes == null || !routes.isArray() || routes.isEmpty()) {
                log.warn("Goong Direction empty routes for {} → {}", originStr, destStr);
                return Optional.empty();
            }
            JsonNode leg = routes.get(0).path("legs");
            if (!leg.isArray() || leg.isEmpty()) {
                return Optional.empty();
            }
            JsonNode distance = leg.get(0).path("distance");
            // meters in .value, or plain number
            BigDecimal meters = null;
            if (distance.isObject()) {
                meters = decimal(distance, "value");
            } else if (distance.isNumber()) {
                meters = distance.decimalValue();
            }
            if (meters == null || meters.signum() < 0) {
                return Optional.empty();
            }
            return Optional.of(meters.divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP));
        } catch (RestClientException ex) {
            log.warn("Goong Direction failed {} → {}: {}", originStr, destStr, ex.getMessage());
            return Optional.empty();
        }
    }

    /** Best-effort geocode; empty when disabled, no hit, or HTTP error. */
    public Optional<GeoPoint> geocode(String address) {
        if (!enabled() || address == null || address.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = goongRestClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v2/geocode")
                            .queryParam("address", address.trim())
                            .queryParam("api_key", properties.apiKey().trim())
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
            JsonNode first = firstResult(root, "geocode", address);
            if (first == null) {
                return Optional.empty();
            }
            JsonNode location = first.path("geometry").path("location");
            BigDecimal lat = decimal(location, "lat");
            BigDecimal lng = decimal(location, "lng");
            if (lat == null || lng == null) {
                return Optional.empty();
            }
            return Optional.of(new GeoPoint(lat, lng));
        } catch (RestClientException ex) {
            log.warn("Goong geocode failed for address={}: {}", address, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Gợi ý địa điểm khi gõ (Goong Place Autocomplete V2).
     *
     * @see <a href="https://help.goong.io/kb/rest-api-v2/autocomplete-rest-api-v2/autocomplete-v2/">Autocomplete V2</a>
     */
    public List<GeoPlaceSuggestionResponse> autocomplete(String input, GeoPoint bias) {
        if (!enabled() || input == null || input.isBlank()) {
            return List.of();
        }
        String query = input.trim();
        if (query.length() < 2) {
            return List.of();
        }
        try {
            JsonNode root = goongRestClient
                    .get()
                    .uri(uriBuilder -> {
                        var b = uriBuilder
                                .path("/v2/place/autocomplete")
                                .queryParam("input", query)
                                .queryParam("api_key", properties.apiKey().trim())
                                .queryParam("limit", 8)
                                .queryParam("has_deprecated_administrative_unit", "true");
                        if (bias != null && bias.latitude() != null && bias.longitude() != null) {
                            b.queryParam(
                                    "location",
                                    bias.latitude().toPlainString()
                                            + ","
                                            + bias.longitude().toPlainString());
                        }
                        return b.build();
                    })
                    .retrieve()
                    .body(JsonNode.class);
            if (root == null) {
                return List.of();
            }
            String status = text(root, "status");
            if (status != null && !"OK".equalsIgnoreCase(status) && !"ok".equalsIgnoreCase(status)) {
                log.warn("Goong autocomplete status={} for {}", status, query);
                return List.of();
            }
            JsonNode predictions = root.get("predictions");
            if (predictions == null || !predictions.isArray() || predictions.isEmpty()) {
                return List.of();
            }
            List<GeoPlaceSuggestionResponse> out = new ArrayList<>();
            for (JsonNode p : predictions) {
                String placeId = text(p, "place_id");
                String description = text(p, "description");
                if (placeId == null || description == null) {
                    continue;
                }
                JsonNode structured = p.path("structured_formatting");
                out.add(new GeoPlaceSuggestionResponse(
                        placeId,
                        description,
                        firstNonBlank(text(structured, "main_text"), description),
                        text(structured, "secondary_text")));
            }
            return List.copyOf(out);
        } catch (RestClientException ex) {
            log.warn("Goong autocomplete failed for input={}: {}", query, ex.getMessage());
            return List.of();
        }
    }

    /**
     * Chi tiết địa điểm theo {@code place_id} (sau khi chọn gợi ý).
     *
     * @see <a href="https://help.goong.io/kb/rest-api-v2/place-detail-rest-api-v2/place-detail-place-detail-v2/">Place Detail V2</a>
     */
    public Optional<GeoPlaceDetailResponse> placeDetail(String placeId) {
        if (!enabled() || placeId == null || placeId.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = goongRestClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v2/place/detail")
                            .queryParam("place_id", placeId.trim())
                            .queryParam("api_key", properties.apiKey().trim())
                            .queryParam("has_deprecated_administrative_unit", "true")
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
            if (root == null) {
                return Optional.empty();
            }
            String status = text(root, "status");
            if (status != null && !"OK".equalsIgnoreCase(status) && !"ok".equalsIgnoreCase(status)) {
                log.warn("Goong place detail status={} for {}", status, placeId);
                return Optional.empty();
            }
            JsonNode result = root.get("result");
            if (result == null || result.isMissingNode() || result.isNull()) {
                return Optional.empty();
            }
            JsonNode location = result.path("geometry").path("location");
            BigDecimal lat = decimal(location, "lat");
            BigDecimal lng = decimal(location, "lng");
            if (lat == null || lng == null) {
                return Optional.empty();
            }
            return Optional.of(new GeoPlaceDetailResponse(
                    firstNonBlank(text(result, "place_id"), placeId.trim()),
                    text(result, "name"),
                    firstNonBlank(text(result, "formatted_address"), text(result, "name")),
                    lat,
                    lng));
        } catch (RestClientException ex) {
            log.warn("Goong place detail failed for placeId={}: {}", placeId, ex.getMessage());
            return Optional.empty();
        }
    }

    /** Reverse geocode pin → address parts for form fill. */
    public Optional<GeoReverseResponse> reverse(BigDecimal latitude, BigDecimal longitude) {
        if (!enabled() || latitude == null || longitude == null) {
            return Optional.empty();
        }
        String latlng = latitude.toPlainString() + "," + longitude.toPlainString();
        try {
            JsonNode root = goongRestClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v2/geocode")
                            .queryParam("latlng", latlng)
                            .queryParam("api_key", properties.apiKey().trim())
                            .queryParam("has_deprecated_administrative_unit", "true")
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
            JsonNode first = firstResult(root, "reverse", latlng);
            if (first == null) {
                return Optional.empty();
            }
            JsonNode compound = first.path("compound");
            JsonNode deprecated = first.path("deprecated_compound");
            String province = firstNonBlank(text(compound, "province"), text(deprecated, "province"));
            String ward = firstNonBlank(text(compound, "commune"), text(deprecated, "commune"));
            String district = text(deprecated, "district");
            String formatted = text(first, "formatted_address");
            String name = text(first, "name");
            String line1 = firstNonBlank(name, streetFromFormatted(formatted, ward, district, province));

            GeoPoint point = new GeoPoint(latitude, longitude);
            // Cùng quy tắc với lưu địa chỉ / báo giá: đường đi Goong → chim bay (estimated).
            DistanceResult dist = distanceTo(point);
            BigDecimal km = dist != null ? dist.distanceKm() : GeoDistance.kmBetween(shopLocation(), point);
            boolean estimated = dist == null || dist.estimated();
            BigDecimal radius = deliveryRadiusKm();
            boolean inRadius = km != null && radius != null && km.compareTo(radius) <= 0;

            return Optional.of(new GeoReverseResponse(
                    latitude, longitude, km, inRadius, estimated, line1, ward, district, province, formatted));
        } catch (RestClientException ex) {
            log.warn("Goong reverse failed for latlng={}: {}", latlng, ex.getMessage());
            return Optional.empty();
        }
    }

    private JsonNode firstResult(JsonNode root, String op, String detail) {
        if (root == null) {
            return null;
        }
        String status = text(root, "status");
        if (status != null && !"OK".equalsIgnoreCase(status) && !"ok".equalsIgnoreCase(status)) {
            log.warn("Goong {} status={} for {}", op, status, detail);
            return null;
        }
        JsonNode results = root.get("results");
        if (results == null || !results.isArray() || results.isEmpty()) {
            return null;
        }
        return results.get(0);
    }

    /** Drop trailing admin parts from formatted address to keep street-ish line1. */
    private static String streetFromFormatted(String formatted, String ward, String district, String province) {
        if (formatted == null || formatted.isBlank()) {
            return null;
        }
        String result = formatted;
        for (String part : new String[] {ward, district, province}) {
            if (part == null || part.isBlank()) {
                continue;
            }
            result = result.replace(", " + part, "").replace(part, "").trim();
            if (result.endsWith(",")) {
                result = result.substring(0, result.length() - 1).trim();
            }
        }
        return result.isBlank() ? formatted : result;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        JsonNode child = node.get(field);
        return child == null || child.isNull() ? null : child.asText();
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull()) {
            return null;
        }
        if (child.isNumber()) {
            return child.decimalValue();
        }
        try {
            return new BigDecimal(child.asText());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
