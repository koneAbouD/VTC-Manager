package com.tmk.vtcmanager.infrastructure.persistence.postgresql.adapter;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.ChauffeurArrete;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PartCollective;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.arrete.StatutArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.operation.ModePaiement;
import com.tmk.vtcmanager.application.ports.persistence.ArreteCompteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ArreteCompteRepositoryAdapter implements ArreteCompteRepository {

    /**
     * Clé du verrou consultatif des arrêtés. Arbitraire, mais fixe : c'est elle
     * seule qui fait que deux sessions parlent bien du même verrou.
     */
    private static final long CLE_VERROU_ARRETE = 774_213_905L;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void verrouillerExecution() {
        // Consultatif et lié à la transaction : relâché au commit comme au
        // rollback, sans table ni ligne à verrouiller — il n'existe aucun
        // enregistrement qui représenterait « l'ensemble des créances ouvertes ».
        // La fonction renvoie le type `void` de Postgres, qui ne se convertit en
        // rien d'utile : on consomme le résultat sans chercher à le lire.
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(?)", rs -> null, CLE_VERROU_ARRETE);
    }

    /** En-tête + libellé du périmètre : l'immatriculation quand l'arrêté porte sur un véhicule. */
    private static final String SELECT_ENTETE = """
            SELECT a.*, v.immatriculation AS perimetre_libelle
            FROM arretes_compte a
            LEFT JOIN vehicules v ON a.perimetre = 'VEHICULE' AND v.id = a.perimetre_id""";

    private static final RowMapper<ArreteCompte> ARRETE_MAPPER = (rs, i) -> ArreteCompte.builder()
            .id(rs.getLong("id"))
            .perimetre(PerimetreArrete.valueOf(rs.getString("perimetre")))
            .perimetreId(rs.getLong("perimetre_id"))
            .periodeDebut(rs.getDate("periode_debut").toLocalDate())
            .periodeFin(rs.getDate("periode_fin").toLocalDate())
            .dateArrete(rs.getDate("date_arrete").toLocalDate())
            .reference(rs.getString("reference"))
            .statut(StatutArrete.valueOf(rs.getString("statut")))
            .motifAnnulation(rs.getString("motif_annulation"))
            .perimetreLibelle(rs.getString("perimetre_libelle"))
            .build();

    private static final RowMapper<LigneArrete> LIGNE_MAPPER = (rs, i) -> LigneArrete.builder()
            .id(rs.getLong("id"))
            .arreteId(rs.getLong("arrete_id"))
            .document(TypeDocumentCreance.valueOf(rs.getString("document_type")))
            .documentId(rs.getLong("document_id"))
            .chauffeurId(rs.getObject("chauffeur_id", Long.class))
            .vehiculeId(rs.getObject("vehicule_id", Long.class))
            .montant(rs.getBigDecimal("montant"))
            .sens(SensArrete.valueOf(rs.getString("sens")))
            .operationId(rs.getObject("operation_id", Long.class))
            .immatriculation(rs.getString("immatriculation"))
            .chauffeurNom(rs.getString("chauffeur_nom"))
            .montantDu(rs.getBigDecimal("montant_du"))
            .resteApres(rs.getBigDecimal("reste_apres"))
            .dateDocument(rs.getDate("date_document") != null
                    ? rs.getDate("date_document").toLocalDate() : null)
            .build();

    private static final RowMapper<DetteRestanteArrete> DETTE_MAPPER = (rs, i) -> DetteRestanteArrete.builder()
            .id(rs.getLong("id"))
            .arreteId(rs.getLong("arrete_id"))
            .document(TypeDocumentCreance.valueOf(rs.getString("document_type")))
            .documentId(rs.getLong("document_id"))
            .chauffeurId(rs.getObject("chauffeur_id", Long.class))
            .vehiculeId(rs.getObject("vehicule_id", Long.class))
            .montantDu(rs.getBigDecimal("montant_du"))
            .reste(rs.getBigDecimal("reste"))
            .chauffeurNom(rs.getString("chauffeur_nom"))
            .immatriculation(rs.getString("immatriculation"))
            .dateDocument(rs.getDate("date_document") != null
                    ? rs.getDate("date_document").toLocalDate() : null)
            .build();

    private static final RowMapper<PartCollective> PART_MAPPER = (rs, i) -> PartCollective.builder()
            .arreteId(rs.getLong("arrete_id"))
            .document(TypeDocumentCreance.valueOf(rs.getString("document_type")))
            .documentId(rs.getLong("document_id"))
            .chauffeurId(rs.getLong("chauffeur_id"))
            .chauffeurNom(rs.getString("chauffeur_nom"))
            .du(rs.getBigDecimal("du"))
            .regle(rs.getBigDecimal("regle"))
            .build();

    private static final RowMapper<ReglementArrete> REGLEMENT_MAPPER = (rs, i) -> ReglementArrete.builder()
            .id(rs.getLong("id"))
            .arreteId(rs.getLong("arrete_id"))
            .chauffeurId(rs.getLong("chauffeur_id"))
            .chauffeurNom(rs.getString("chauffeur_nom"))
            .totalCotisations(rs.getBigDecimal("total_cotisations"))
            .totalCreancesCompensees(rs.getBigDecimal("total_creances_compensees"))
            .partDettesCollectives(rs.getBigDecimal("part_dettes_collectives"))
            .montantNet(rs.getBigDecimal("montant_net"))
            .reliquatReporte(rs.getBigDecimal("reliquat_reporte"))
            .reliquatAnterieur(rs.getBigDecimal("reliquat_anterieur"))
            .modePaiement(rs.getString("mode_paiement") != null
                    ? ModePaiement.valueOf(rs.getString("mode_paiement")) : null)
            .compteTresorerieId(rs.getObject("compte_tresorerie_id", Long.class))
            .operationDecaissementId(rs.getObject("operation_decaissement_id", Long.class))
            .build();

    @Override
    public ArreteCompte enregistrerEntete(ArreteCompte a) {
        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO arretes_compte
                    (perimetre, perimetre_id, periode_debut, periode_fin, date_arrete,
                     reference, statut, motif_annulation, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                RETURNING id
                """, Long.class,
                a.getPerimetre().name(), a.getPerimetreId(), a.getPeriodeDebut(), a.getPeriodeFin(),
                a.getDateArrete(), a.getReference(), a.getStatut().name(), a.getMotifAnnulation());
        a.setId(id);
        return a;
    }

    @Override
    public void enregistrerLignes(List<LigneArrete> lignes) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO lignes_arrete
                    (arrete_id, document_type, document_id, chauffeur_id, vehicule_id, montant, sens, operation_id,
                     reste_apres, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                lignes, lignes.size(),
                (ps, l) -> {
                    ps.setLong(1, l.getArreteId());
                    ps.setString(2, l.getDocument().name());
                    ps.setLong(3, l.getDocumentId());
                    ps.setObject(4, l.getChauffeurId());
                    ps.setObject(5, l.getVehiculeId());
                    ps.setBigDecimal(6, l.getMontant());
                    ps.setString(7, l.getSens().name());
                    ps.setObject(8, l.getOperationId());
                    ps.setBigDecimal(9, l.getResteApres());
                });
    }

    @Override
    public void enregistrerReglements(List<ReglementArrete> reglements) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO reglements_arrete
                    (arrete_id, chauffeur_id, total_cotisations, total_creances_compensees,
                     montant_net, reliquat_reporte, mode_paiement, compte_tresorerie_id,
                     operation_decaissement_id, reliquat_anterieur, part_dettes_collectives, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                reglements, reglements.size(),
                (ps, r) -> {
                    ps.setLong(1, r.getArreteId());
                    ps.setLong(2, r.getChauffeurId());
                    ps.setBigDecimal(3, r.getTotalCotisations());
                    ps.setBigDecimal(4, r.getTotalCreancesCompensees());
                    ps.setBigDecimal(5, r.getMontantNet());
                    ps.setBigDecimal(6, r.getReliquatReporte());
                    ps.setString(7, r.getModePaiement() != null ? r.getModePaiement().name() : null);
                    ps.setObject(8, r.getCompteTresorerieId());
                    ps.setObject(9, r.getOperationDecaissementId());
                    ps.setBigDecimal(10, r.getReliquatAnterieur() != null
                            ? r.getReliquatAnterieur() : BigDecimal.ZERO);
                    ps.setBigDecimal(11, r.getPartDettesCollectives());
                });
    }

    @Override
    public void enregistrerDettesRestantes(List<DetteRestanteArrete> dettes) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO dettes_restantes_arrete
                    (arrete_id, document_type, document_id, chauffeur_id, vehicule_id, montant_du, reste, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW())
                """,
                dettes, dettes.size(),
                (ps, d) -> {
                    ps.setLong(1, d.getArreteId());
                    ps.setString(2, d.getDocument().name());
                    ps.setLong(3, d.getDocumentId());
                    ps.setObject(4, d.getChauffeurId());
                    ps.setObject(5, d.getVehiculeId());
                    ps.setBigDecimal(6, d.getMontantDu());
                    ps.setBigDecimal(7, d.getReste());
                });
    }

    @Override
    public void enregistrerPartsCollectives(List<PartCollective> parts) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO parts_collectives_arrete
                    (arrete_id, document_type, document_id, chauffeur_id, du, regle, created_at)
                VALUES (?, ?, ?, ?, ?, ?, NOW())
                """,
                parts, parts.size(),
                (ps, p) -> {
                    ps.setLong(1, p.getArreteId());
                    ps.setString(2, p.getDocument().name());
                    ps.setLong(3, p.getDocumentId());
                    ps.setLong(4, p.getChauffeurId());
                    ps.setBigDecimal(5, p.part());
                    ps.setBigDecimal(6, p.getRegle());
                });
    }

    @Override
    public List<PartCollective> findPartsCollectivesOuvertes(Long vehiculeId) {
        return jdbcTemplate.query("""
                SELECT p.*, NULLIF(TRIM(CONCAT(ch.prenom, ' ', ch.nom)), '') AS chauffeur_nom
                FROM parts_collectives_arrete p
                JOIN (SELECT d.document_type, d.document_id, MAX(d.arrete_id) AS arrete_id
                      FROM parts_collectives_arrete d
                      JOIN arretes_compte a ON a.id = d.arrete_id
                      WHERE a.statut = 'VALIDE' AND a.perimetre = 'VEHICULE' AND a.perimetre_id = ?
                      GROUP BY d.document_type, d.document_id) dernier
                  ON dernier.document_type = p.document_type
                 AND dernier.document_id = p.document_id
                 AND dernier.arrete_id = p.arrete_id
                LEFT JOIN chauffeurs ch ON ch.id = p.chauffeur_id
                WHERE p.du > p.regle
                ORDER BY p.chauffeur_id, p.id
                """, PART_MAPPER, vehiculeId);
    }

    @Override
    public Optional<ArreteCompte> findById(Long id) {
        List<ArreteCompte> entetes = jdbcTemplate.query(
                SELECT_ENTETE + " WHERE a.id = ?", ARRETE_MAPPER, id);
        if (entetes.isEmpty()) return Optional.empty();

        ArreteCompte arrete = entetes.get(0);
        // Le jour couvert par chaque document, joint depuis sa table d'origine :
        // une seule des quatre jointures aboutit, celle du document_type de la
        // ligne, donc le COALESCE ne choisit qu'entre des NULL et la bonne date.
        // Le mapping reprend celui de v_creances_chauffeurs — même définition du
        // « jour » d'une créance des deux côtés.
        arrete.setLignes(jdbcTemplate.query("""
                SELECT la.*, v.immatriculation,
                       NULLIF(TRIM(CONCAT(ch.prenom, ' ', ch.nom)), '') AS chauffeur_nom,
                       COALESCE(lc.date_cotisation, lr.date_recette,
                                lp.date_faute, lp.date_generation,
                                ct.date_infraction) AS date_document,
                       COALESCE(lr.montant_attendu, lp.montant, ct.montant) AS montant_du
                FROM lignes_arrete la
                LEFT JOIN vehicules v ON v.id = la.vehicule_id
                LEFT JOIN chauffeurs ch ON ch.id = la.chauffeur_id
                LEFT JOIN lignes_cotisation lc
                       ON la.document_type = 'COTISATION' AND lc.id = la.document_id
                LEFT JOIN lignes_recette lr
                       ON la.document_type = 'RECETTE' AND lr.id = la.document_id
                LEFT JOIN lignes_penalite lp
                       ON la.document_type = 'PENALITE' AND lp.id = la.document_id
                LEFT JOIN contraventions ct
                       ON la.document_type = 'CONTRAVENTION' AND ct.id = la.document_id
                WHERE la.arrete_id = ?
                ORDER BY la.sens DESC, la.id
                """, LIGNE_MAPPER, id));
        arrete.setReglements(jdbcTemplate.query("""
                SELECT r.*, TRIM(CONCAT(ch.prenom, ' ', ch.nom)) AS chauffeur_nom
                FROM reglements_arrete r
                JOIN chauffeurs ch ON ch.id = r.chauffeur_id
                WHERE r.arrete_id = ?
                ORDER BY r.id
                """, REGLEMENT_MAPPER, id));
        // Même résolution du « jour » que pour les lignes (cf. ci-dessus).
        arrete.setDettesRestantes(jdbcTemplate.query("""
                SELECT d.*, v.immatriculation,
                       NULLIF(TRIM(CONCAT(ch.prenom, ' ', ch.nom)), '') AS chauffeur_nom,
                       COALESCE(lr.date_recette, lp.date_faute, lp.date_generation,
                                ct.date_infraction) AS date_document
                FROM dettes_restantes_arrete d
                LEFT JOIN vehicules v ON v.id = d.vehicule_id
                LEFT JOIN chauffeurs ch ON ch.id = d.chauffeur_id
                LEFT JOIN lignes_recette lr
                       ON d.document_type = 'RECETTE' AND lr.id = d.document_id
                LEFT JOIN lignes_penalite lp
                       ON d.document_type = 'PENALITE' AND lp.id = d.document_id
                LEFT JOIN contraventions ct
                       ON d.document_type = 'CONTRAVENTION' AND ct.id = d.document_id
                WHERE d.arrete_id = ?
                ORDER BY date_document NULLS LAST, d.id
                """, DETTE_MAPPER, id));
        arrete.setPartsCollectives(jdbcTemplate.query("""
                SELECT p.*, NULLIF(TRIM(CONCAT(ch.prenom, ' ', ch.nom)), '') AS chauffeur_nom
                FROM parts_collectives_arrete p
                LEFT JOIN chauffeurs ch ON ch.id = p.chauffeur_id
                WHERE p.arrete_id = ?
                ORDER BY p.id
                """, PART_MAPPER, id));
        return Optional.of(arrete);
    }

    @Override
    public Optional<ArreteCompte> findPrecedent(PerimetreArrete perimetre, Long perimetreId,
                                                LocalDate avant, Long arreteId) {
        return jdbcTemplate.query(SELECT_ENTETE + """
                 WHERE a.perimetre = ? AND a.perimetre_id = ? AND a.statut = 'VALIDE'
                   AND a.periode_fin < ? AND a.id < ?
                 ORDER BY a.periode_fin DESC, a.id DESC
                 LIMIT 1
                """, ARRETE_MAPPER, perimetre.name(), perimetreId, avant,
                arreteId != null ? arreteId : Long.MAX_VALUE).stream().findFirst();
    }

    @Override
    public List<ArreteCompte> findAll(LocalDate debut, LocalDate fin) {
        StringBuilder sql = new StringBuilder(SELECT_ENTETE + " WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (debut != null) {
            sql.append(" AND a.date_arrete >= ?");
            args.add(debut);
        }
        if (fin != null) {
            sql.append(" AND a.date_arrete <= ?");
            args.add(fin);
        }
        sql.append(" ORDER BY a.date_arrete DESC, a.id DESC");

        List<ArreteCompte> entetes = jdbcTemplate.query(sql.toString(), ARRETE_MAPPER, args.toArray());
        for (ArreteCompte a : entetes) {
            a.setReglements(jdbcTemplate.query("""
                    SELECT r.*, TRIM(CONCAT(ch.prenom, ' ', ch.nom)) AS chauffeur_nom
                    FROM reglements_arrete r
                    JOIN chauffeurs ch ON ch.id = r.chauffeur_id
                    WHERE r.arrete_id = ?
                    ORDER BY r.id
                    """, REGLEMENT_MAPPER, a.getId()));
        }
        return entetes;
    }

    @Override
    public List<ArreteCompte> findByBeneficiaire(Long chauffeurId) {
        List<ArreteCompte> entetes = jdbcTemplate.query(SELECT_ENTETE + """
                 WHERE EXISTS (SELECT 1 FROM reglements_arrete r
                               WHERE r.arrete_id = a.id AND r.chauffeur_id = ?)
                 ORDER BY a.date_arrete DESC, a.id DESC
                """, ARRETE_MAPPER, chauffeurId);
        for (ArreteCompte a : entetes) {
            a.setReglements(jdbcTemplate.query("""
                    SELECT r.*, TRIM(CONCAT(ch.prenom, ' ', ch.nom)) AS chauffeur_nom
                    FROM reglements_arrete r
                    JOIN chauffeurs ch ON ch.id = r.chauffeur_id
                    WHERE r.arrete_id = ?
                    ORDER BY r.id
                    """, REGLEMENT_MAPPER, a.getId()));
        }
        return entetes;
    }

    @Override
    public List<ChauffeurArrete> findChauffeursConcernes(Long arreteId) {
        // Les règlements ne suffisent pas : un chauffeur sans dépôt dont un
        // collègue solde la dette n'en a pas, il ne figure que dans les lignes
        // qui portent sa créance.
        return jdbcTemplate.query("""
                SELECT ch.id, TRIM(CONCAT(ch.prenom, ' ', ch.nom)) AS chauffeur_nom, ch.telephone
                FROM chauffeurs ch
                WHERE ch.id IN (SELECT r.chauffeur_id FROM reglements_arrete r WHERE r.arrete_id = ?
                                UNION
                                SELECT la.chauffeur_id FROM lignes_arrete la WHERE la.arrete_id = ?)
                ORDER BY chauffeur_nom, ch.id
                """,
                (rs, i) -> new ChauffeurArrete(rs.getLong("id"), rs.getString("chauffeur_nom"),
                        rs.getString("telephone")),
                arreteId, arreteId);
    }

    @Override
    public void annuler(Long id, String motif) {
        jdbcTemplate.update(
                "UPDATE arretes_compte SET statut = 'ANNULE', motif_annulation = ?, updated_at = NOW() WHERE id = ?",
                motif, id);
    }

    @Override
    public boolean existsByReference(String reference) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM arretes_compte WHERE reference = ?", Integer.class, reference);
        return count != null && count > 0;
    }

    /**
     * Un arrêté valide a-t-il déjà pris ce document dans son décompte ?
     *
     * <p>Les lignes d'un arrêté annulé ne comptent pas : le contre-passage a
     * remis la créance en circulation, et elle peut de nouveau changer de main.
     */
    @Override
    public boolean existeLigneValidePourDocument(TypeDocumentCreance document, Long documentId) {
        if (document == null || documentId == null) return false;
        Boolean existe = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM lignes_arrete la
                    JOIN arretes_compte a ON a.id = la.arrete_id
                    WHERE la.document_type = ?
                      AND la.document_id = ?
                      AND a.statut = 'VALIDE')
                """, Boolean.class, document.name(), documentId);
        return Boolean.TRUE.equals(existe);
    }

    @Override
    public Map<Long, String> referencesArreteParOperationCompensation(Collection<Long> operationIds) {
        Map<Long, String> references = new HashMap<>();
        List<Long> ids = operationIds == null ? List.of()
                : operationIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return references;
        String marqueurs = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        jdbcTemplate.query("""
                SELECT la.operation_id, a.reference
                FROM lignes_arrete la
                JOIN arretes_compte a ON a.id = la.arrete_id
                WHERE la.operation_id IN (%s)
                  AND la.sens = 'DEBIT'
                  AND a.statut = 'VALIDE'
                """.formatted(marqueurs),
                rs -> { references.put(rs.getLong("operation_id"), rs.getString("reference")); },
                ids.toArray());
        return references;
    }
}
