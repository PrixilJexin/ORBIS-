package com.orbis;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.orbis.tenancy.TenantRepository;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.springframework.data.jpa.repository.Query;

/** Structural guarantees: tenant scoping cannot be bypassed and module internals stay private. */
class ArchitectureTest {
    private static final JavaClasses CLASSES = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests()).importPackages("com.orbis");


    /** Every query declared on a tenant repository must be tenant-scoped (by name or by explicit :tenantId in @Query). */
    private static final ArchCondition<JavaClass> ALL_QUERIES_TENANT_SCOPED = new ArchCondition<>("declare only tenant-scoped queries") {
        @Override public void check(JavaClass repo, ConditionEvents events) {
            for (JavaMethod m : repo.getMethods()) {
                if (!m.getOwner().equals(repo)) continue;
                boolean scoped = m.getName().contains("TenantId") || m.getName().equals("flush")
                        || (m.isAnnotatedWith(Query.class) && m.getAnnotationOfType(Query.class).value().contains(":tenantId"));
                if (!scoped) events.add(SimpleConditionEvent.violated(m, repo.getSimpleName() + "." + m.getName() + " is not tenant-scoped"));
            }
        }
    };

    private static final ArchRule tenantRepositoriesOnlyDeclareScopedQueries = classes()
            .that().areInterfaces().and().areAssignableTo(TenantRepository.class).and().doNotHaveSimpleName("TenantRepository")
            .should(ALL_QUERIES_TENANT_SCOPED);

    private static final ArchRule businessRepositoriesUseTenantRepository = classes()
            .that().resideInAnyPackage("com.orbis.supplier..", "com.orbis.procurement..", "com.orbis.workflow..", "com.orbis.inventory..", "com.orbis.receiving..", "com.orbis.invoice..", "com.orbis.storage..", "com.orbis.payment..", "com.orbis.budget..", "com.orbis.fx..")
            .and().haveSimpleNameEndingWith("Repository")
            .should().beAssignableTo(TenantRepository.class);

    private static final ArchRule controllersDoNotTouchRepositories = noClasses()
            .that().haveSimpleNameEndingWith("Controller")
            .should().dependOnClassesThat(simpleNameEndingWith("Repository"));

    private static final ArchRule supplierRepositoriesArePrivateToSupplierModule = noClasses()
            .that().resideOutsideOfPackage("com.orbis.supplier..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.supplier..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule procurementRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.procurement..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.procurement..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule workflowRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.workflow..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.workflow..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule inventoryRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.inventory..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.inventory..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule receivingRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.receiving..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.receiving..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule invoiceRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.invoice..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.invoice..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule paymentRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.payment..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.payment..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule budgetRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.budget..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.budget..").and(simpleNameEndingWith("Repository")));

    private static final ArchRule fxRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.fx..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.fx..").and(simpleNameEndingWith("Repository")));

    /** Invoices know nothing about payment runs; payment runs use the invoice module's service API. */
    private static final ArchRule invoicesDoNotDependOnPayments = noClasses()
            .that().resideInAPackage("com.orbis.invoice..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.payment.."));

    private static final ArchRule storageRepositoriesArePrivate = noClasses()
            .that().resideOutsideOfPackage("com.orbis.storage..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.storage..").and(simpleNameEndingWith("Repository")));

    /** Storage knows nothing about the modules whose documents it holds; they plug in through AttachmentTarget. */
    private static final ArchRule storageIsIndependentOfBusinessModules = noClasses()
            .that().resideInAPackage("com.orbis.storage..")
            .should().dependOnClassesThat(resideInAnyPackage("com.orbis.procurement..", "com.orbis.receiving..", "com.orbis.invoice..", "com.orbis.inventory..", "com.orbis.supplier..", "com.orbis.workflow.."));

    private static final ArchRule inventoryIsIndependentOfProcurementAndReceiving = noClasses()
            .that().resideInAPackage("com.orbis.inventory..")
            .should().dependOnClassesThat(resideInAnyPackage("com.orbis.procurement..", "com.orbis.receiving..", "com.orbis.workflow.."));

    private static final ArchRule supplierModuleDoesNotDependOnProcurement = noClasses()
            .that().resideInAPackage("com.orbis.supplier..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.procurement.."));

    private static final ArchRule workflowDoesNotDependOnProcurement = noClasses()
            .that().resideInAPackage("com.orbis.workflow..")
            .should().dependOnClassesThat(resideInAPackage("com.orbis.procurement.."));

    @Test void tenantRepositoriesOnlyDeclareScopedQueriesHolds() { tenantRepositoriesOnlyDeclareScopedQueries.check(CLASSES); }
    @Test void businessRepositoriesUseTenantRepositoryHolds() { businessRepositoriesUseTenantRepository.check(CLASSES); }
    @Test void controllersDoNotTouchRepositoriesHolds() { controllersDoNotTouchRepositories.check(CLASSES); }
    @Test void supplierRepositoriesArePrivateHolds() { supplierRepositoriesArePrivateToSupplierModule.check(CLASSES); }
    @Test void procurementRepositoriesArePrivateHolds() { procurementRepositoriesArePrivate.check(CLASSES); }
    @Test void workflowRepositoriesArePrivateHolds() { workflowRepositoriesArePrivate.check(CLASSES); }
    @Test void supplierDoesNotDependOnProcurementHolds() { supplierModuleDoesNotDependOnProcurement.check(CLASSES); }
    @Test void inventoryRepositoriesArePrivateHolds() { inventoryRepositoriesArePrivate.check(CLASSES); }
    @Test void receivingRepositoriesArePrivateHolds() { receivingRepositoriesArePrivate.check(CLASSES); }
    @Test void invoiceRepositoriesArePrivateHolds() { invoiceRepositoriesArePrivate.check(CLASSES); }
    @Test void paymentRepositoriesArePrivateHolds() { paymentRepositoriesArePrivate.check(CLASSES); }
    @Test void fxRepositoriesArePrivateHolds() { fxRepositoriesArePrivate.check(CLASSES); }
    @Test void budgetRepositoriesArePrivateHolds() { budgetRepositoriesArePrivate.check(CLASSES); }
    @Test void invoicesDoNotDependOnPaymentsHolds() { invoicesDoNotDependOnPayments.check(CLASSES); }
    @Test void storageRepositoriesArePrivateHolds() { storageRepositoriesArePrivate.check(CLASSES); }
    @Test void storageIsIndependentHolds() { storageIsIndependentOfBusinessModules.check(CLASSES); }
    @Test void inventoryIsIndependentHolds() { inventoryIsIndependentOfProcurementAndReceiving.check(CLASSES); }
    @Test void workflowDoesNotDependOnProcurementHolds() { workflowDoesNotDependOnProcurement.check(CLASSES); }

    /** Guard against rules that silently match nothing: the same rule shapes must fail on a real dependency. */
    @Test void rulesAreLive() {
        ArchRule mustFail = noClasses().that().resideInAPackage("com.orbis.procurement..").should().dependOnClassesThat(resideInAPackage("com.orbis.supplier.."));
        assertThatThrownBy(() -> mustFail.check(CLASSES)).isInstanceOf(AssertionError.class);
        ArchRule scopedMustFail = classes().that().areInterfaces().and().areAssignableTo(TenantRepository.class).and().haveSimpleName("SupplierRepository")
                .should(new ArchCondition<JavaClass>("never hold") { @Override public void check(JavaClass c, ConditionEvents e) { e.add(SimpleConditionEvent.violated(c, "forced")); } });
        assertThatThrownBy(() -> scopedMustFail.check(CLASSES)).isInstanceOf(AssertionError.class);
    }
}
