package at.undok.undok.client.repository;

import at.undok.undok.client.model.dto.KeyCountProjection;
import at.undok.undok.client.model.entity.Client;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface ClientRepo extends JpaRepository<Client, UUID> {

    List<Client> findByKeyword(String keyword);

    boolean existsByKeyword(String keyword);

    List<Client> findByStatusOrderByCreatedAtDesc(String status);

    long countByStatus(String status);


    @Query(value = """
            select count(*) from (
                select cl.*
                from clients cl, counselings co
                where cl.id = co.client_id
                  and co.counseling_date >= :from
                  and co.counseling_date < :to
                except
                select cl.*
                from clients cl, counselings co
                where cl.id = co.client_id
                  and co.counseling_date < :from
            ) as sub
            """, nativeQuery = true)
    long countClientsWithFirstCounselingInRange(LocalDateTime from, LocalDateTime to);

    /**
     * Counselings in range for clients who need an interpreter, grouped by the
     * counseling language of the counseling's case (CASE-scoped join_category).
     */
    @Query(value = "SELECT COALESCE(ca.name, 'unbekannt') as key, COUNT(*) as count " +
            "FROM counselings co " +
            "JOIN clients cl ON cl.id = co.client_id " +
            "LEFT JOIN join_category jc ON jc.entity_id = co.case_id " +
            "AND jc.entity_type = 'CASE' " +
            "AND jc.category_type = 'COUNSELING_LANGUAGE' " +
            "LEFT JOIN categories ca ON ca.id = jc.category_id " +
            "WHERE cl.interpretation_necessary = true " +
            "AND co.counseling_date >= :fromDate " +
            "AND co.counseling_date < :toDate " +
            "GROUP BY COALESCE(ca.name, 'unbekannt')",
            nativeQuery = true)
    List<KeyCountProjection> countByLanguageInDateRange(
            @Param("fromDate") LocalDateTime fromDate,
            @Param("toDate") LocalDateTime toDate
    );

    @Query("SELECT COALESCE(cl.nationality, 'keine Angabe') as key, COUNT(DISTINCT cl.id) as count " +
            "FROM Client cl JOIN cl.counselings co " +
            "WHERE co.counselingDate >= :fromDate " +
            "AND co.counselingDate < :toDate " +
            "GROUP BY cl.nationality")
    List<KeyCountProjection> countByNationalityInDateRange(
            @Param("fromDate") LocalDateTime fromDate,
            @Param("toDate") LocalDateTime toDate
    );

    @Query("SELECT COALESCE(cl.gender, 'unbekannt') as key, COUNT(DISTINCT cl.id) as count " +
            "FROM Client cl " +
            "JOIN cl.counselings co " +
            "WHERE co.counselingDate >= :fromDate " +
            "AND co.counselingDate < :toDate " +
            "GROUP BY cl.gender")
    List<KeyCountProjection> countByGenderInDateRange(@Param("fromDate") LocalDateTime fromDate,
                                                      @Param("toDate") LocalDateTime toDate);

    /**
     * Clients with a counseling in range, grouped by the sector of the counseling's case
     * (CASE-scoped join_category). Multi-select: a client counts once per sector.
     */
    @Query(value = "SELECT COALESCE(ca.name, 'unbekannt') as key, COUNT(DISTINCT co.client_id) as count " +
            "FROM counselings co " +
            "LEFT JOIN join_category jc ON jc.entity_id = co.case_id " +
            "AND jc.entity_type = 'CASE' " +
            "AND jc.category_type = 'SECTOR' " +
            "LEFT JOIN categories ca ON ca.id = jc.category_id " +
            "WHERE co.counseling_date >= :fromDate " +
            "AND co.counseling_date < :toDate " +
            "GROUP BY COALESCE(ca.name, 'unbekannt')",
            nativeQuery = true)
    List<KeyCountProjection> countBySectorInDateRange(@Param("fromDate") LocalDateTime fromDate,
                                                      @Param("toDate") LocalDateTime toDate);

    @Query(value = "SELECT ca.name as key, COUNT(*) as count " +
            "FROM categories ca " +
            "JOIN join_category jc ON ca.id = jc.category_id " +
            "JOIN counselings co ON co.id = jc.entity_id " +
            "WHERE ca.type = 'ACTIVITY' " +
            "AND jc.entity_type = 'COUNSELING' " +
            "AND co.counseling_date >= :fromDate " +
            "AND co.counseling_date < :toDate " +
            "GROUP BY ca.name",
            nativeQuery = true)
    List<KeyCountProjection> countByActivityInDateRange(
            @Param("fromDate") LocalDateTime fromDate,
            @Param("toDate") LocalDateTime toDate
    );

    /**
     * Full-text search across keyword, last_name, first_name, and comment fields
     * Uses PostgreSQL's ts_rank for relevance scoring
     */
    @Query(value = """
        SELECT c.*, ts_rank(c.search_vector, websearch_to_tsquery('german', :searchTerm)) AS rank
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        ORDER BY rank DESC
        """, nativeQuery = true)
    List<Client> fullTextSearch(@Param("searchTerm") String searchTerm);

    /**
     * Full-text search with date range filter (uses created_at)
     */
    @Query(value = """
        SELECT c.*, ts_rank(c.search_vector, websearch_to_tsquery('german', :searchTerm)) AS rank
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        AND c.created_at >= :startDate
        AND c.created_at <= :endDate
        ORDER BY rank DESC
        """, nativeQuery = true)
    List<Client> fullTextSearchWithDateRange(
            @Param("searchTerm") String searchTerm,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate
    );

    /**
     * Full-text search with pagination support
     */
    @Query(value = """
        SELECT c.*, ts_rank(c.search_vector, websearch_to_tsquery('german', :searchTerm)) AS rank
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        ORDER BY rank DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<Client> fullTextSearchWithPagination(
            @Param("searchTerm") String searchTerm,
            @Param("limit") int limit,
            @Param("offset") int offset
    );

    /**
     * Full-text search with pagination and date range
     */
    @Query(value = """
        SELECT c.*, ts_rank(c.search_vector, websearch_to_tsquery('german', :searchTerm)) AS rank
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        AND c.created_at >= :startDate
        AND c.created_at <= :endDate
        ORDER BY rank DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<Client> fullTextSearchWithPaginationAndDateRange(
            @Param("searchTerm") String searchTerm,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate,
            @Param("limit") int limit,
            @Param("offset") int offset
    );

    /**
     * Count results with date range for pagination
     */
    @Query(value = """
        SELECT COUNT(*)
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        AND c.created_at >= :startDate
        AND c.created_at <= :endDate
        """, nativeQuery = true)
    long countFullTextSearchWithDateRange(
            @Param("searchTerm") String searchTerm,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate
    );

    /**
     * Count results for pagination
     */
    @Query(value = """
        SELECT COUNT(*)
        FROM clients c
        WHERE c.search_vector @@ websearch_to_tsquery('german', :searchTerm)
        """, nativeQuery = true)
    long countFullTextSearch(@Param("searchTerm") String searchTerm);

    /**
     * Find clients connected to categories of a specific type matching the search term.
     * Categories are linked to cases, which are linked to clients.
     *
     * @param searchTerm the search term to match against category names
     * @param categoryType the category type (e.g., INDUSTRY_UNION, COUNSELING_LANGUAGE, ORIGIN_OF_ATTENTION)
     */
    @Query(value = """
        SELECT DISTINCT c.*
        FROM clients c
        JOIN cases ca ON ca.client_id = c.id
        JOIN join_category jc ON jc.entity_id = ca.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'CASE'
          AND jc.category_type = :categoryType
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
        """, nativeQuery = true)
    List<Client> findClientsByCategoryName(
            @Param("searchTerm") String searchTerm,
            @Param("categoryType") String categoryType);

    /**
     * Find clients connected to categories of specific types matching the search term.
     * Categories are linked to cases, which are linked to clients.
     *
     * @param searchTerm the search term to match against category names
     * @param categoryTypes list of category types to search
     */
    @Query(value = """
        SELECT DISTINCT c.*
        FROM clients c
        JOIN cases ca ON ca.client_id = c.id
        JOIN join_category jc ON jc.entity_id = ca.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'CASE'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
        UNION
        SELECT DISTINCT c.*
        FROM clients c
        JOIN counselings co ON co.client_id = c.id
        JOIN join_category jc ON jc.entity_id = co.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'COUNSELING'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
        """, nativeQuery = true)
    List<Client> findClientsByCategoryNames(
            @Param("searchTerm") String searchTerm,
            @Param("categoryTypes") List<String> categoryTypes);

    @Query(value = """
        SELECT DISTINCT c.*
        FROM clients c
        JOIN cases ca ON ca.client_id = c.id
        JOIN join_category jc ON jc.entity_id = ca.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'CASE'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
          AND ca.created_at >= :startDate
          AND ca.created_at <= :endDate
        UNION
        SELECT DISTINCT c.*
        FROM clients c
        JOIN counselings co ON co.client_id = c.id
        JOIN join_category jc ON jc.entity_id = co.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'COUNSELING'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
          AND co.counseling_date >= :startDate
          AND co.counseling_date <= :endDate
        """, nativeQuery = true)
    List<Client> findClientsByCategoryNamesWithDateRange(
            @Param("searchTerm") String searchTerm,
            @Param("categoryTypes") List<String> categoryTypes,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate);

    /**
     * Find clients whose email contains the term (case-insensitive), or whose telephone number
     * contains the term's digits. Phone numbers are compared digits-only on both sides, so
     * "0664 123-45" matches "0664/12345". A term is only compared with phone numbers if it looks
     * like one (only digits, spaces and + / ( ) . -) and has at least 4 digits, so neither short
     * numbers nor digits inside an email address or a name (e.g. "maria1993@gmail.com") hit
     * unrelated clients.
     */
    @Query(value = """
        SELECT c.*
        FROM clients c
        WHERE lower(c.email) LIKE '%' || lower(:searchTerm) || '%'
           OR (:searchTerm ~ '^[0-9 +/().-]+$'
               AND length(regexp_replace(:searchTerm, '[^0-9]', '', 'g')) >= 4
               AND regexp_replace(c.telephone, '[^0-9]', '', 'g')
                   LIKE '%' || regexp_replace(:searchTerm, '[^0-9]', '', 'g') || '%')
        """, nativeQuery = true)
    List<Client> findClientsByContactData(@Param("searchTerm") String searchTerm);

    /**
     * Same as {@link #findClientsByContactData(String)}, filtered by created_at.
     */
    @Query(value = """
        SELECT c.*
        FROM clients c
        WHERE (lower(c.email) LIKE '%' || lower(:searchTerm) || '%'
           OR (:searchTerm ~ '^[0-9 +/().-]+$'
               AND length(regexp_replace(:searchTerm, '[^0-9]', '', 'g')) >= 4
               AND regexp_replace(c.telephone, '[^0-9]', '', 'g')
                   LIKE '%' || regexp_replace(:searchTerm, '[^0-9]', '', 'g') || '%'))
          AND c.created_at >= :startDate
          AND c.created_at <= :endDate
        """, nativeQuery = true)
    List<Client> findClientsByContactDataWithDateRange(@Param("searchTerm") String searchTerm,
                                                       @Param("startDate") LocalDateTime startDate,
                                                       @Param("endDate") LocalDateTime endDate);

    /**
     * Projection interface for client ID with matched category name
     */
    interface ClientCategoryMatch {
        UUID getClientId();
        String getCategoryName();
        String getCategoryType();
    }

    /**
     * Find matching category names for clients.
     * Returns pairs of (client_id, category_name) for building the matchedCategories list.
     */
    @Query(value = """
        SELECT c.id as clientId, cat.name as categoryName, jc.category_type as categoryType
        FROM clients c
        JOIN cases ca ON ca.client_id = c.id
        JOIN join_category jc ON jc.entity_id = ca.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'CASE'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
        UNION
        SELECT c.id as clientId, cat.name as categoryName, jc.category_type as categoryType
        FROM clients c
        JOIN counselings co ON co.client_id = c.id
        JOIN join_category jc ON jc.entity_id = co.id
        JOIN categories cat ON jc.category_id = cat.id
        WHERE jc.entity_type = 'COUNSELING'
          AND jc.category_type IN (:categoryTypes)
          AND lower(unaccent(cat.name)) LIKE '%' || lower(unaccent(:searchTerm)) || '%'
        """, nativeQuery = true)
    List<ClientCategoryMatch> findMatchedCategoriesForClients(
            @Param("searchTerm") String searchTerm,
            @Param("categoryTypes") List<String> categoryTypes);

}
