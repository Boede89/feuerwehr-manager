package de.feuerwehr.manager.einsatzapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.einsatzapp.HydrantCatalogService.NearestHydrant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HydrantCatalogServiceTest {

    private final HydrantCatalogService catalog = new HydrantCatalogService(new ObjectMapper());

    @Test
    void loadsSchwalmtalHydrants() {
        assertThat(catalog.size()).isEqualTo(1219);
    }

    @Test
    void nearestReturnsThreeSortedHydrants() {
        List<NearestHydrant> nearest = catalog.nearest(51.2174881, 6.2764468, 3);
        assertThat(nearest).hasSize(3);
        assertThat(nearest.get(0).label()).isEqualTo("Stöckener Weg 18");
        assertThat(nearest.get(0).distanceMeters()).isZero();
        assertThat(nearest.get(0).distanceMeters()).isLessThanOrEqualTo(nearest.get(1).distanceMeters());
        assertThat(nearest.get(1).distanceMeters()).isLessThanOrEqualTo(nearest.get(2).distanceMeters());
    }

    @Test
    void nearestWithoutCoordinatesIsEmpty() {
        assertThat(catalog.nearest(null, 6.27, 3)).isEmpty();
    }
}
