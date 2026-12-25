package org.gregochr.liminal.session;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * What tells of the music or of some lights asks first whether the session still has them: what a newer session took
 * is not told of. The guard is tested in {@link TakenAlertsTest}; this holds every telling to it.
 */
class GuardedTellingTest {

    @Test
    void whatTendsTheMusicOrTheLightsTellsOnlyThroughTheGuard() {
        noClasses()
            .that().belongToAnyOf(WakeSeek.class, WakeKeep.class, WakeMusic.class, EndActions.class, Fade.class,
                Lights.class)
            .should().callMethod(Session.class, "alert", String.class, String.class)
            .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackagesOf(Session.class));
    }
}
