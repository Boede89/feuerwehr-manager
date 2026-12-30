package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class HydrantCatalogService {

    private static final int ROAD_CANDIDATES = 15;
    private static final String FOOT_TABLE_URL =
            "https://routing.openstreetmap.de/routed-foot/table/v1/foot/";

    public record Hydrant(
            String id, double lat, double lng, String street, String houseNumber, String city) {}

    public record NearestHydrant(
            String id,
            String label,
            String street,
            String houseNumber,
            double lat,
            double lng,
            int distanceMeters) {}

    private final List<Hydrant> hydrants;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String, List<NearestHydrant>> roadCache = new ConcurrentHashMap<>();

    public HydrantCatalogService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.hydrants = load(objectMapper);
    }

    public List<NearestHydrant> nearest(Double lat, Double lng, int limit) {
        if (lat == null || lng == null || limit <= 0 || hydrants.isEmpty()) {
            return List.of();
        }
        String cacheKey = cacheKey(lat, lng, limit);
        List<NearestHydrant> cached = roadCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        List<NearestHydrant> air = nearestByAir(lat, lng, Math.max(limit, ROAD_CANDIDATES));
        List<NearestHydrant> ranked = withRoadDistances(lat, lng, air);
        if (ranked == null) {
            return air.subList(0, Math.min(limit, air.size()));
        }
        ranked.sort(Comparator.comparingInt(NearestHydrant::distanceMeters).thenComparing(NearestHydrant::id));
        List<NearestHydrant> result = List.copyOf(ranked.subList(0, Math.min(limit, ranked.size())));
        roadCache.put(cacheKey, result);
        return result;
    }

    int size() {
        return hydrants.size();
    }

    List<NearestHydrant> nearestByAir(double lat, double lng, int limit) {
        List<NearestHydrant> ranked = new ArrayList<>(hydrants.size());
        for (Hydrant hydrant : hydrants) {
            ranked.add(toNearest(hydrant, lat, lng, airMeters(lat, lng, hydrant)));
        }
        ranked.sort(Comparator.comparingInt(NearestHydrant::distanceMeters).thenComparing(NearestHydrant::id));
        if (ranked.size() > limit) {
            return new ArrayList<>(ranked.subList(0, limit));
        }
        return ranked;
    }

    private List<NearestHydrant> withRoadDistances(double lat, double lng, List<NearestHydrant> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        try {
            StringBuilder coords = new StringBuilder();
            coords.append(formatCoord(lng)).append(',').append(formatCoord(lat));
            for (NearestHydrant hydrant : candidates) {
                coords.append(';').append(formatCoord(hydrant.lng())).append(',').append(formatCoord(hydrant.lat()));
            }
            String url = FOOT_TABLE_URL + coords + "?sources=0&annotations=distance";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "FeuerwehrManager-EinsatzApp/1.0")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return null;
            }
            JsonNode distances = objectMapper.readTree(response.body()).path("distances");
            if (!distances.isArray() || distances.isEmpty() || !distances.get(0).isArray()) {
                return null;
            }
            JsonNode row = distances.get(0);
            List<NearestHydrant> ranked = new ArrayList<>(candidates.size());
            for (int i = 0; i < candidates.size(); i++) {
                NearestHydrant hydrant = candidates.get(i);
                JsonNode value = row.path(i + 1);
                int meters = hydrant.distanceMeters();
                if (value.isNumber()) {
                    meters = (int) Math.round(value.asDouble());
                }
                ranked.add(new NearestHydrant(
                        hydrant.id(),
                        hydrant.label(),
                        hydrant.street(),
                        hydrant.houseNumber(),
                        hydrant.lat(),
                        hydrant.lng(),
                        meters));
            }
            return ranked;
        } catch (Exception e) {
            return null;
        }
    }

    private static NearestHydrant toNearest(Hydrant hydrant, double lat, double lng, int meters) {
        return new NearestHydrant(
                hydrant.id(),
                label(hydrant.street(), hydrant.houseNumber()),
                hydrant.street(),
                hydrant.houseNumber(),
                hydrant.lat(),
                hydrant.lng(),
                meters);
    }

    static String label(String street, String houseNumber) {
        boolean hasStreet = street != null && !street.isBlank();
        boolean hasHouse = houseNumber != null && !houseNumber.isBlank();
        if (hasStreet && hasHouse) {
            return street.trim() + " " + houseNumber.trim();
        }
        if (hasStreet) {
            return street.trim();
        }
        return "Hydrant ohne Adresse";
    }

    static double distanceMeters(double lat1, double lng1, double lat2, double lng2) {
        double earth = 6371000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2);
        double sinLng = Math.sin(dLng / 2);
        double h = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        return 2 * earth * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    private static int airMeters(double lat, double lng, Hydrant hydrant) {
        return (int) Math.round(distanceMeters(lat, lng, hydrant.lat(), hydrant.lng()));
    }

    private static String cacheKey(double lat, double lng, int limit) {
        return String.format(Locale.ROOT, "%.5f,%.5f,%d", lat, lng, limit);
    }

    private static String formatCoord(double value) {
        return String.format(Locale.ROOT, "%.7f", value);
    }

    private static List<Hydrant> load(ObjectMapper objectMapper) {
        ClassPathResource resource = new ClassPathResource("hydrants/schwalmtal-hydrants.json");
        try (InputStream in = resource.getInputStream()) {
            List<Hydrant> loaded = objectMapper.readValue(in, new TypeReference<>() {});
            return loaded == null ? List.of() : List.copyOf(loaded);
        } catch (IOException e) {
            throw new IllegalStateException("Hydrantenliste konnte nicht geladen werden", e);
        }
    }
}
