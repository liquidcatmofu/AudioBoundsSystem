package io.github.liquidcatmofu.abs.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioBoundsTest {
    private static final double EPSILON = 1.0e-9;

    @Test
    void computesNormalizedDistanceForEveryShape() {
        assertEquals(0.5, new AudioBounds(BoundsShape.SPHERE, 10, 1, 1, 1)
                .normalizedDistance(3, 4, 0), EPSILON);
        assertEquals(1.0, new AudioBounds(BoundsShape.BOX, 1, 20, 10, 8)
                .normalizedDistance(10, 0, 0), EPSILON);
        assertEquals(1.0, new AudioBounds(BoundsShape.CYLINDER, 5, 1, 1, 8)
                .normalizedDistance(3, 4, 4), EPSILON);
        assertEquals(0.5, new AudioBounds(BoundsShape.HEMISPHERE, 10, 1, 1, 8)
                .normalizedDistance(3, 4, 4), EPSILON);
    }

    @Test
    void hemisphereRejectsPointsBelowItsBase() {
        assertEquals(1.0, new AudioBounds(BoundsShape.HEMISPHERE, 10, 1, 1, 8)
                .normalizedDistance(0, -0.01, 0), EPSILON);
    }

    @Test
    void curvesStayWithinUnitGainAndDecrease() {
        for (FalloffCurve curve : FalloffCurve.values()) {
            double start = curve.gain(0.0);
            double middle = curve.gain(0.5);
            double end = curve.gain(1.0);
            assertEquals(1.0, start, EPSILON, curve.name());
            assertTrue(start >= middle, curve.name());
            assertTrue(middle >= end, curve.name());
            assertTrue(end >= 0.0 && end <= 1.0, curve.name());
        }
    }

    @Test
    void curveInputsAreClamped() {
        for (FalloffCurve curve : FalloffCurve.values()) {
            assertEquals(curve.gain(0.0), curve.gain(-10.0), EPSILON, curve.name());
            assertEquals(0.0, curve.gain(1.0), EPSILON, curve.name());
            assertEquals(0.0, curve.gain(10.0), EPSILON, curve.name());
        }
    }

    @Test
    void everyCurveIsSilentAtAndOutsideConfiguredBounds() {
        for (FalloffCurve curve : FalloffCurve.values()) {
            assertEquals(0.0, curve.gain(1.0), EPSILON, curve.name());
            assertEquals(0.0, curve.gain(1.01), EPSILON, curve.name());
        }
    }

    @Test
    void everyShapeReachesItsSilentBoundary() {
        AudioBounds sphere = new AudioBounds(BoundsShape.SPHERE, 10, 1, 1, 1);
        AudioBounds box = new AudioBounds(BoundsShape.BOX, 1, 20, 10, 8);
        AudioBounds cylinder = new AudioBounds(BoundsShape.CYLINDER, 5, 1, 1, 8);
        AudioBounds hemisphere = new AudioBounds(BoundsShape.HEMISPHERE, 10, 1, 1, 8);

        assertEquals(1.0, sphere.normalizedDistance(10, 0, 0), EPSILON);
        assertTrue(sphere.normalizedDistance(10.01, 0, 0) > 1.0);
        assertEquals(1.0, box.normalizedDistance(0, 4, 0), EPSILON);
        assertTrue(box.normalizedDistance(0, 4.01, 0) > 1.0);
        assertEquals(1.0, cylinder.normalizedDistance(0, 4, 0), EPSILON);
        assertTrue(cylinder.normalizedDistance(0, 4.01, 0) > 1.0);
        assertEquals(1.0, hemisphere.normalizedDistance(0, 8, 0), EPSILON);
        assertTrue(hemisphere.normalizedDistance(0, 8.01, 0) > 1.0);
    }

    @Test
    void everyShapeAndCurveMatchesAnInteriorExampleAndTheHardCutoff() {
        record GainExample(BoundsShape shape, double... expectedGains) {}
        FalloffCurve[] curves = {
                FalloffCurve.LINEAR, FalloffCurve.LOGARITHMIC,
                FalloffCurve.SMOOTH_STEP, FalloffCurve.INVERSE_SQUARE
        };
        GainExample[] examples = {
                new GainExample(BoundsShape.SPHERE, 0.4375, 0.323727637417, 0.40673828125, 0.259898477157),
                new GainExample(BoundsShape.BOX, 0.2, 0.135160274837, 0.104, 0.147928994083),
                new GainExample(BoundsShape.CYLINDER, 1.0 / 3, 0.236617484610, 0.259259259259, 0.2),
                new GainExample(BoundsShape.HEMISPHERE, 0.496108890731, 0.376295647547, 0.494163453925, 0.304399524376)
        };
        for (GainExample example : examples) {
            AudioBounds bounds = new AudioBounds(example.shape(), 16, 20, 16, 12);
            double interior = bounds.normalizedDistance(8, 4, 1);
            double boundaryX = example.shape() == BoundsShape.BOX ? 10 : 16;
            double boundary = bounds.normalizedDistance(boundaryX, 0, 0);
            double outside = bounds.normalizedDistance(boundaryX + 0.125, 0, 0);
            for (int index = 0; index < curves.length; index++) {
                FalloffCurve curve = curves[index];
                String combination = example.shape() + "/" + curve;
                assertEquals(example.expectedGains()[index], curve.gain(interior), EPSILON, combination);
                assertEquals(0.0, curve.gain(boundary), EPSILON, combination + " boundary");
                assertEquals(0.0, curve.gain(outside), EPSILON, combination + " outside");
            }
        }
    }

    @Test
    void invalidDimensionsCannotProduceNonFinitePlaybackDistance() {
        AudioBounds bounds = new AudioBounds(null,
                Double.NaN, 0.0, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);

        assertEquals(BoundsShape.SPHERE, bounds.getShape());
        assertEquals(AudioBounds.MIN_DIMENSION, bounds.getRadius(), EPSILON);
        assertEquals(AudioBounds.MIN_DIMENSION, bounds.getWidth(), EPSILON);
        assertEquals(AudioBounds.MIN_DIMENSION, bounds.getDepth(), EPSILON);
        assertEquals(AudioBounds.MIN_DIMENSION, bounds.getHeight(), EPSILON);
        assertTrue(Double.isFinite(bounds.normalizedDistance(0, 0, 0)));
        assertTrue(bounds.normalizedDistance(1, 0, 0) > 1.0);
    }
}
