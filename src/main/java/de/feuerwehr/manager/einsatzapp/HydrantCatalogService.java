package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class HydrantCatalogService {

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

    public HydrantCatalogService(ObjectMapper objectMapper) {
        this.hydrants = load(objectMapper);
    }

    public List<NearestHydrant> nearest(Double lat, Double lng, int limit) {
        if (lat == null || lng == null || limit <= 0 || hydrants.isEmpty()) {
            return List.of();
        }
        List<NearestHydrant> ranked = new ArrayList<>(hydrants.size());
        for (Hydrant hydrant : hydrants) {
            ranked.add(toNearest(hydrant, lat, lng));
        }
        ranked.sort(Comparator.comparingInt(NearestHydrant::distanceMeters).thenComparing(NearestHydrant::id));
        if (ranked.size() > limit) {
            return List.copyOf(ranked.subList(0, limit));
        }
        return List.copyOf(ranked);
    }

    int size() {
        return hydrants.size();
    }

    private static NearestHydrant toNearest(Hydrant hydrant, double lat, double lng) {
        int meters = (int) Math.round(distanceMeters(lat, lng, hydrant.lat(), hydrant.lng()));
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
