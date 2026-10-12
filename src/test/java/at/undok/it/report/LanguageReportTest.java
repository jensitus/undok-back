package at.undok.it.report;

import at.undok.it.IntegrationTestBase;
import at.undok.undok.client.model.dto.LanguageCount;
import at.undok.undok.client.model.entity.Case;
import at.undok.undok.client.model.entity.Category;
import at.undok.undok.client.model.entity.Client;
import at.undok.undok.client.model.entity.Counseling;
import at.undok.undok.client.model.entity.JoinCategory;
import at.undok.undok.client.repository.CaseRepo;
import at.undok.undok.client.repository.CategoryRepo;
import at.undok.undok.client.repository.ClientRepo;
import at.undok.undok.client.repository.CounselingRepo;
import at.undok.undok.client.repository.JoinCategoryRepo;
import at.undok.undok.client.service.ReportService;
import at.undok.undok.client.util.CategoryType;
import at.undok.undok.client.util.StatusService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The counseling language moved from clients.language to CASE-scoped join_category rows.
 * The language report must read it from there, and only for clients who need an interpreter.
 */
@DisplayName("Language report for counselings that required an interpreter")
public class LanguageReportTest extends IntegrationTestBase {

    private static final LocalDateTime FROM = LocalDateTime.of(1999, 1, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(1999, 12, 31, 23, 59);

    @Autowired
    private ReportService reportService;

    @Autowired
    private CategoryRepo categoryRepo;

    @Autowired
    private JoinCategoryRepo joinCategoryRepo;

    @Autowired
    private ClientRepo clientRepo;

    @Autowired
    private CaseRepo caseRepo;

    @Autowired
    private CounselingRepo counselingRepo;

    private Client givenClient(Boolean interpreterNecessary, String legacyLanguage) {
        Client client = new Client();
        client.setKeyword("client-" + UUID.randomUUID());
        client.setStatus(StatusService.STATUS_ACTIVE);
        client.setInterpreterNecessary(interpreterNecessary);
        client.setLanguage(legacyLanguage);
        client.setCreatedAt(LocalDateTime.now());
        return clientRepo.saveAndFlush(client);
    }

    private Case givenCase(Client client) {
        Case theCase = new Case();
        theCase.setClientId(client.getId());
        theCase.setStatus(StatusService.STATUS_OPEN);
        theCase.setCreatedAt(LocalDateTime.now());
        return caseRepo.saveAndFlush(theCase);
    }

    private Category givenLanguage(String name) {
        Category category = new Category();
        category.setName(name + " " + UUID.randomUUID());
        category.setType(CategoryType.COUNSELING_LANGUAGE);
        category.setCreatedAt(LocalDateTime.now());
        return categoryRepo.saveAndFlush(category);
    }

    private void link(Category language, Case theCase) {
        JoinCategory joinCategory = new JoinCategory();
        joinCategory.setCategoryId(language.getId());
        joinCategory.setEntityId(theCase.getId());
        joinCategory.setCategoryType(CategoryType.COUNSELING_LANGUAGE);
        joinCategory.setEntityType("CASE");
        joinCategory.setCreatedAt(LocalDateTime.now());
        joinCategoryRepo.saveAndFlush(joinCategory);
    }

    private void givenCounseling(Client client, Case theCase, LocalDateTime date) {
        Counseling counseling = new Counseling();
        counseling.setClient(client);
        counseling.setCounselingCase(theCase);
        counseling.setCounselingDate(date);
        counseling.setStatus(StatusService.STATUS_ACTIVE);
        counseling.setCreatedAt(LocalDateTime.now());
        counselingRepo.saveAndFlush(counseling);
    }

    private Map<String, Long> report() {
        return reportService.countByLanguageInDateRange(FROM, TO).stream()
                            .collect(Collectors.toMap(LanguageCount::language, LanguageCount::count));
    }

    @Test
    @Transactional
    @DisplayName("counts counselings per case language, ignoring the legacy clients.language column")
    void shouldCountByCaseLanguage() {
        Client client = givenClient(true, "Legacy-Sprache");
        Case theCase = givenCase(client);
        Category arabisch = givenLanguage("Arabisch");
        link(arabisch, theCase);
        givenCounseling(client, theCase, FROM.plusDays(10));
        givenCounseling(client, theCase, FROM.plusDays(20));

        Map<String, Long> result = report();

        assertThat(result).containsEntry(arabisch.getName(), 2L);
        assertThat(result).doesNotContainKey("Legacy-Sprache");
    }

    @Test
    @Transactional
    @DisplayName("leaves out clients who do not need an interpreter")
    void shouldOnlyCountClientsNeedingAnInterpreter() {
        Category serbisch = givenLanguage("Serbisch");
        for (Boolean interpreterNecessary : new Boolean[]{false, null}) {
            Client client = givenClient(interpreterNecessary, null);
            Case theCase = givenCase(client);
            link(serbisch, theCase);
            givenCounseling(client, theCase, FROM.plusDays(10));
        }

        assertThat(report()).doesNotContainKey(serbisch.getName());
    }

    @Test
    @Transactional
    @DisplayName("ignores counselings outside the date range")
    void shouldRespectDateRange() {
        Client client = givenClient(true, null);
        Case theCase = givenCase(client);
        Category latein = givenLanguage("Latein");
        link(latein, theCase);
        givenCounseling(client, theCase, FROM.minusDays(1));
        givenCounseling(client, theCase, TO.plusDays(1));

        assertThat(report()).doesNotContainKey(latein.getName());
    }

    @Test
    @Transactional
    @DisplayName("a case with two languages counts the counseling once per language")
    void shouldCountEachLanguageOfTheCase() {
        Client client = givenClient(true, null);
        Case theCase = givenCase(client);
        Category tuerkisch = givenLanguage("Türkisch");
        Category kurdisch = givenLanguage("Kurdisch");
        link(tuerkisch, theCase);
        link(kurdisch, theCase);
        givenCounseling(client, theCase, FROM.plusDays(10));

        assertThat(report())
                .containsEntry(tuerkisch.getName(), 1L)
                .containsEntry(kurdisch.getName(), 1L);
    }

    @Test
    @Transactional
    @DisplayName("a case without a language is reported as 'unbekannt'")
    void shouldReportMissingLanguageAsUnknown() {
        Client client = givenClient(true, null);
        givenCounseling(client, givenCase(client), FROM.plusDays(10));

        assertThat(report()).containsKey("unbekannt");
    }
}
