package com.unfurl.dcp.claim;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the {@code deployment_shape} dependency qualifier (DCP HLD-C2 A.5.1) and the shared qualifier reading it uses:
 * which shapes a dependency lists, and whether it applies to a component deployed in a given shape.
 */
class DependenciesDeploymentShapeTest {

    /** Shapes are returned in written order, trimmed; the first qualifier wins and other qualifiers are ignored. */
    @Test
    void deploymentShapesOfReadsTheListedShapes() {
        assertThat(Dependencies.deploymentShapesOf(
                "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE"))
                .containsExactly("CONTAINERIZED_SERVICE");
        assertThat(Dependencies.deploymentShapesOf(
                "store@v1?deployment_shape= STANDALONE_JAVA_APP , CONTAINERIZED_SERVICE&deployment_shape=IN_PROCESS_LIBRARY"))
                .containsExactly("STANDALONE_JAVA_APP", "CONTAINERIZED_SERVICE");
    }

    /** Without the qualifier the list is empty, meaning every shape; malformed items are kept for the validator. */
    @Test
    void absentQualifierIsEmptyAndMalformedItemsAreKept() {
        assertThat(Dependencies.deploymentShapesOf("object-storage@v1?owner=customer-storage")).isEmpty();
        assertThat(Dependencies.deploymentShapesOf("object-storage@v1?deployment_shapes=CONTAINERIZED_SERVICE")).isEmpty();
        assertThat(Dependencies.deploymentShapesOf("object-storage@v1?deployment_shape=")).containsExactly("");
        assertThat(Dependencies.deploymentShapesOf("object-storage@v1?deployment_shape=A,")).containsExactly("A", "");
    }

    /** Blank or missing dependency text has no shape list and applies everywhere. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void blankDependencyHasNoShapes(String dependency) {
        assertThat(Dependencies.deploymentShapesOf(dependency)).isEmpty();
        assertThat(Dependencies.appliesInShape(dependency, "CONTAINERIZED_SERVICE")).isTrue();
    }

    /** A dependency applies in the listed shapes only, and in every shape when it lists none. */
    @ParameterizedTest
    @CsvSource({
            "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE,CONTAINERIZED_SERVICE,true",
            "object-storage@v1?owner=customer-storage&deployment_shape=CONTAINERIZED_SERVICE,MANAGED_EXTERNAL_ADAPTER,false",
            "object-storage@v1?owner=customer-storage,MANAGED_EXTERNAL_ADAPTER,true"
    })
    void appliesInShapeFollowsTheList(String dependency, String shape, boolean applies) {
        assertThat(Dependencies.appliesInShape(dependency, shape)).isEqualTo(applies);
    }

    /** The shared reader tells a key written empty from an absent one, and matches whole keys only. */
    @Test
    void qualifierOfDistinguishesEmptyFromAbsent() {
        assertThat(Dependencies.qualifierOf("a@v1?owner=", "owner")).contains("");
        assertThat(Dependencies.qualifierOf("a@v1?ownerx=host", "owner")).isEmpty();
        assertThat(Dependencies.qualifierOf("a@v1", "owner")).isEmpty();
        assertThat(Dependencies.qualifierOf("a@v1?transport=jdbc&owner=customer-db", "transport")).contains("jdbc");
        assertThat(List.of(Dependencies.ownerOf("a@v1?owner= fabric &owner=host"))).containsExactly("fabric");
    }
}
