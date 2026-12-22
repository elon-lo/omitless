package com.yu.omitless.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * 验证架构约束
 *
 * @author elonlo
 * @since 0.1.0
 */
class ArchitectureTest {

    /**
     * 参与架构检查的生产类, 不包含测试类
     */
    private static final JavaClasses ALL_CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.yu.omitless");

    @Test
    void featurePackagesAreFreeOfCycles() {
        slices().matching("com.yu.omitless.(*)..")
                .should().beFreeOfCycles()
                .check(ALL_CLASSES);
    }

    @Test
    void controllersDoNotDependOnMappers() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAPackage("..mapper..")
                .check(ALL_CLASSES);
    }
}
