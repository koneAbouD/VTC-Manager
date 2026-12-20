package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.chauffeur.Chauffeur;
import com.tmk.vtcmanager.application.domain.cotisation.LigneCotisation;
import com.tmk.vtcmanager.application.domain.cotisation.LigneCotisationFiltres;
import com.tmk.vtcmanager.application.domain.cotisation.StatutLigneCotisation;
import com.tmk.vtcmanager.application.domain.finance.LigneCreance;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.ports.persistence.ChauffeurRepository;
import com.tmk.vtcmanager.application.ports.persistence.CreanceRepository;
import com.tmk.vtcmanager.application.ports.persistence.LigneCotisationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Arrêté de compte : le fonds de cotisation du chauffeur éteint ses créances
 * ouvertes, de la plus ancienne à la plus récente, et ce qui reste lui est
 * restitué. C'est un calcul d'argent rendu à une personne : une erreur
 * d'allocation se paie en espèces.
 *
 * <p>Ce use case n'écrit rien — il ne fait que calculer.</p>
 */
class CalculerCompteCourantUseCaseTest {

    private static final Long CHAUFFEUR = 1L;
    /** Second chauffeur du même véhicule, pour la mutualisation du fonds. */
    private static final Long AUTRE = 2L;
    private static final Long TROISIEME = 3L;
    private static final Long VEHICULE = 5L;
    private static final LocalDate DEBUT = LocalDate.of(2026, 3, 1);
    private static final LocalDate FIN = LocalDate.of(2026, 3, 31);

    private LigneCotisationRepository ligneCotisationRepository;
    private CreanceRepository creanceRepository;
    private ChauffeurRepository chauffeurRepository;
    private CalculerCompteCourantUseCase useCase;

    @BeforeEach
    void setUp() {
        ligneCotisationRepository = mock(LigneCotisationRepository.class);
        creanceRepository = mock(CreanceRepository.class);
        chauffeurRepository = mock(ChauffeurRepository.class);

        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of());
        when(creanceRepository.getLignesCreance(anyLong())).thenReturn(List.of());
        when(creanceRepository.getLignesCreanceParVehicule(anyLong())).thenReturn(List.of());
        when(chauffeurRepository.findById(CHAUFFEUR)).thenReturn(Optional.of(
                Chauffeur.builder().id(CHAUFFEUR).prenom("Aya").nom("Kouassi").build()));
        when(chauffeurRepository.findById(AUTRE)).thenReturn(Optional.of(
                Chauffeur.builder().id(AUTRE).prenom("Ibrahim").nom("Traoré").build()));
        when(chauffeurRepository.findById(TROISIEME)).thenReturn(Optional.of(
                Chauffeur.builder().id(TROISIEME).prenom("Salif").nom("Bamba").build()));

        useCase = new CalculerCompteCourantUseCase(
                ligneCotisationRepository, creanceRepository, chauffeurRepository);
    }

    // ── Fixtures ────────────────────────────────────────────────────────────

    private LigneCotisation cotisation(Long id, int encaisse, StatutLigneCotisation statut) {
        return LigneCotisation.builder()
                .id(id).chauffeurId(CHAUFFEUR).vehiculeId(VEHICULE)
                .dateCotisation(DEBUT.plusDays(3)).nomCotisation("Épargne")
                .montantDu(BigDecimal.valueOf(1_000))
                .montantEncaisse(BigDecimal.valueOf(encaisse))
                .statut(statut)
                .build();
    }

    private LigneCreance creance(TypeDocumentCreance type, Long id, int restant, LocalDate date) {
        return LigneCreance.builder()
                .document(type).documentId(id)
                .chauffeurId(CHAUFFEUR).vehiculeId(VEHICULE)
                .dateReference(date)
                .montantDu(BigDecimal.valueOf(restant))
                .montantRegle(BigDecimal.ZERO)
                .restant(BigDecimal.valueOf(restant))
                .build();
    }

    /** Créance déjà réglée en partie : ce qu'elle réclamait, et ce qu'il en reste. */
    private LigneCreance creancePartielle(Long id, int du, int regle, LocalDate date) {
        return LigneCreance.builder()
                .document(TypeDocumentCreance.RECETTE).documentId(id)
                .chauffeurId(CHAUFFEUR).vehiculeId(VEHICULE)
                .dateReference(date)
                .montantDu(BigDecimal.valueOf(du))
                .montantRegle(BigDecimal.valueOf(regle))
                .restant(BigDecimal.valueOf(du - regle))
                .build();
    }

    private LigneCotisation cotisationDe(Long chauffeurId, Long id, int encaisse) {
        return LigneCotisation.builder()
                .id(id).chauffeurId(chauffeurId).vehiculeId(VEHICULE)
                .dateCotisation(DEBUT.plusDays(3)).nomCotisation("Épargne")
                .montantDu(BigDecimal.valueOf(1_000))
                .montantEncaisse(BigDecimal.valueOf(encaisse))
                .statut(StatutLigneCotisation.ENCAISSE)
                .build();
    }

    private LigneCreance creanceDe(Long chauffeurId, Long id, int restant, LocalDate date) {
        return LigneCreance.builder()
                .document(TypeDocumentCreance.RECETTE).documentId(id)
                .chauffeurId(chauffeurId).vehiculeId(VEHICULE)
                .dateReference(date)
                .montantDu(BigDecimal.valueOf(restant))
                .montantRegle(BigDecimal.ZERO)
                .restant(BigDecimal.valueOf(restant))
                .build();
    }

    /**
     * Le dépôt filtre les cotisations par chauffeur ; le mock doit le faire
     * aussi, sans quoi un arrêté par véhicule attribuerait à chacun le fonds de
     * tous et la mutualisation se testerait sur des chiffres faux.
     */
    private void cotisationsDuVehicule(LigneCotisation... lignes) {
        List<LigneCotisation> toutes = List.of(lignes);
        when(ligneCotisationRepository.findByCriteres(any())).thenAnswer(invocation -> {
            LigneCotisationFiltres filtres = invocation.getArgument(0);
            return toutes.stream()
                    .filter(l -> filtres.getChauffeurId() == null
                            || filtres.getChauffeurId().equals(l.getChauffeurId()))
                    .toList();
        });
    }

    /** Les créances du véhicule, servies à leur débiteur comme le fait la vue. */
    private void creancesDuVehicule(LigneCreance... lignes) {
        List<LigneCreance> toutes = List.of(lignes);
        when(creanceRepository.getLignesCreanceParVehicule(VEHICULE)).thenReturn(toutes);
        when(creanceRepository.getLignesCreance(anyLong())).thenAnswer(invocation -> {
            Long chauffeurId = invocation.getArgument(0);
            return toutes.stream().filter(c -> chauffeurId.equals(c.getChauffeurId())).toList();
        });
    }

    /** Contravention du véhicule que personne ne porte : pas de chauffeur. */
    private LigneCreance detteDuVehicule(Long id, int restant, LocalDate date) {
        return LigneCreance.builder()
                .document(TypeDocumentCreance.CONTRAVENTION).documentId(id)
                .chauffeurId(null).vehiculeId(VEHICULE)
                .dateReference(date)
                .montantDu(BigDecimal.valueOf(restant))
                .montantRegle(BigDecimal.ZERO)
                .restant(BigDecimal.valueOf(restant))
                .build();
    }

    private DecompteBeneficiaire decompteDe(List<DecompteBeneficiaire> decomptes, Long chauffeurId) {
        return decomptes.stream().filter(d -> chauffeurId.equals(d.getChauffeurId()))
                .findFirst().orElseThrow(() ->
                        new AssertionError("Aucun décompte pour le chauffeur " + chauffeurId));
    }

    private void cotisations(LigneCotisation... lignes) {
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(lignes));
    }

    private void creances(LigneCreance... lignes) {
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(lignes));
    }

    private DecompteBeneficiaire calculerChauffeur() {
        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);
        assertThat(decomptes).hasSize(1);
        return decomptes.get(0);
    }

    // ── Fonds ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Le fonds est la somme des cotisations réellement encaissées")
    void fonds_somme_des_encaissements() {
        cotisations(cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE),
                cotisation(2L, 400, StatutLigneCotisation.PARTIELLEMENT_ENCAISSE));

        DecompteBeneficiaire decompte = calculerChauffeur();

        assertThat(decompte.getFond()).isEqualByComparingTo("1400");
        assertThat(decompte.getNet()).isEqualByComparingTo("1400");
        assertThat(decompte.getChauffeurNom()).isEqualTo("Aya Kouassi");
    }

    @Test
    @DisplayName("Une cotisation jamais versée n'entre pas dans le fonds")
    void cotisation_non_versee_exclue() {
        cotisations(cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE),
                cotisation(2L, 0, StatutLigneCotisation.EN_ATTENTE));

        assertThat(calculerChauffeur().getFond()).isEqualByComparingTo("1000");
    }

    @ParameterizedTest(name = "cotisation {0} exclue du fonds")
    @EnumSource(value = StatutLigneCotisation.class, names = {"ANNULEE", "RESTITUEE"})
    @DisplayName("Une cotisation annulée ou déjà restituée n'entre pas dans le fonds")
    void statuts_exclus(StatutLigneCotisation statut) {
        cotisations(cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE),
                cotisation(2L, 500, statut));

        assertThat(calculerChauffeur().getFond()).isEqualByComparingTo("1000");
    }

    // ── Compensation ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Le fonds éteint les créances des plus anciennes aux plus récentes")
    void compensation_par_anteriorite() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(
                creance(TypeDocumentCreance.RECETTE, 100L, 6_000, DEBUT.minusDays(30)),
                creance(TypeDocumentCreance.PENALITE, 200L, 5_000, DEBUT.minusDays(10)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        // 10 000 de fonds : la plus ancienne créance est soldée (6 000), la
        // suivante n'est couverte qu'à hauteur du reste (4 000).
        assertThat(decompte.getAllocations()).hasSize(2);
        assertThat(decompte.getAllocations().get(0).getMontant()).isEqualByComparingTo("6000");
        assertThat(decompte.getAllocations().get(1).getMontant()).isEqualByComparingTo("4000");
        assertThat(decompte.getTotalCompense()).isEqualByComparingTo("10000");
        assertThat(decompte.getNet()).isEqualByComparingTo("0");
        // Reliquat : la part de créance non couverte reste due.
        assertThat(decompte.getReliquat()).isEqualByComparingTo("1000");
    }

    @Test
    @DisplayName("Un fonds supérieur aux créances laisse un net à restituer")
    void net_a_restituer() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        assertThat(decompte.getTotalCompense()).isEqualByComparingTo("3000");
        assertThat(decompte.getNet()).isEqualByComparingTo("7000");
        assertThat(decompte.getReliquat()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Sans fonds, aucune créance n'est compensée mais le reliquat reste dû")
    void aucun_fonds() {
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        assertThat(decompte.getFond()).isEqualByComparingTo("0");
        assertThat(decompte.getAllocations()).isEmpty();
        assertThat(decompte.getReliquat()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("Les cotisations ne sont jamais comptées deux fois comme créances")
    void cotisations_exclues_des_creances() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(
                creance(TypeDocumentCreance.COTISATION, 300L, 2_000, DEBUT.minusDays(5)),
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        // Seule la recette impayée est compensée : une cotisation impayée n'est
        // simplement pas dans le fonds, la compter en créance la doublerait.
        assertThat(decompte.getAllocations()).hasSize(1);
        assertThat(decompte.getTotalCompense()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("Une créance déjà soldée n'est pas compensée")
    void creance_soldee_ignoree() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        LigneCreance soldee = creance(TypeDocumentCreance.RECETTE, 100L, 0, DEBUT.minusDays(30));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(soldee));

        assertThat(calculerChauffeur().getAllocations()).isEmpty();
    }

    // ── Périmètre et sélection ──────────────────────────────────────────────

    @Test
    @DisplayName("Sur un périmètre véhicule, seules les créances de ce véhicule sont compensées")
    void perimetre_vehicule_filtre_les_creances() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        LigneCreance autreVehicule = creance(TypeDocumentCreance.RECETTE, 101L, 4_000, DEBUT.minusDays(20));
        autreVehicule.setVehiculeId(99L);
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)),
                autreVehicule));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(decomptes).hasSize(1);
        assertThat(decomptes.get(0).getTotalCompense()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("Un arrêté partiel ne restitue que les cotisations sélectionnées")
    void selection_partielle_des_cotisations() {
        cotisations(cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE),
                cotisation(2L, 4_000, StatutLigneCotisation.ENCAISSE));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                new SelectionArrete(Set.of(2L), null));

        assertThat(decomptes.get(0).getFond()).isEqualByComparingTo("4000");
        assertThat(decomptes.get(0).getCotisations()).extracting(LigneCotisation::getId)
                .containsExactly(2L);
    }

    @Test
    @DisplayName("Un arrêté partiel ne compense que les créances sélectionnées")
    void selection_partielle_des_creances() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)),
                creance(TypeDocumentCreance.PENALITE, 200L, 5_000, DEBUT.minusDays(10)));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                new SelectionArrete(null, Set.of(
                        new SelectionArrete.CreanceKey(TypeDocumentCreance.PENALITE, 200L))));

        assertThat(decomptes.get(0).getTotalCompense()).isEqualByComparingTo("5000");
        assertThat(decomptes.get(0).getNet()).isEqualByComparingTo("5000");
        // La recette décochée reste due : le reliquat la compte quand même.
        assertThat(decomptes.get(0).getReliquat()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("Le reliquat s'arrête à la fin de période ; l'antérieur est repris en tête")
    void reliquat_borne_a_la_periode_et_anterieur_repris() {
        cotisations(cotisation(1L, 4_000, StatutLigneCotisation.ENCAISSE));
        creances(
                // Laissée par la période précédente : soldée en premier.
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(5)),
                // De la période : entamée seulement (1 000 sur 5 000).
                creance(TypeDocumentCreance.CONTRAVENTION, 200L, 5_000, DEBUT.plusDays(10)),
                // Postérieure : ni compensée (fonds épuisé) ni reportée par CETTE période.
                creance(TypeDocumentCreance.RECETTE, 300L, 2_000, FIN.plusDays(2)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        assertThat(decompte.getReliquatAnterieur()).isEqualByComparingTo("3000");
        assertThat(decompte.getTotalCompense()).isEqualByComparingTo("4000");
        assertThat(decompte.getReliquat()).isEqualByComparingTo("4000");
    }

    @Test
    @DisplayName("L'aperçu dit, ligne par ligne, ce qui reste dû après imputation")
    void apercu_reste_apres_par_ligne() {
        cotisations(cotisation(1L, 4_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 10_000, DEBUT.plusDays(1)));

        ArreteCompte apercu = useCase.construireApercu(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        LigneArrete recette = apercu.getLignes().stream()
                .filter(l -> l.getSens() == SensArrete.DEBIT).findFirst().orElseThrow();
        assertThat(recette.getMontant()).isEqualByComparingTo("4000");
        assertThat(recette.getResteApres()).isEqualByComparingTo("6000");
    }

    @Test
    @DisplayName("Décocher une créance ne la fait pas disparaître du reliquat")
    void reliquat_porte_sur_toutes_les_creances_ouvertes() {
        cotisations(cotisation(1L, 2_000, StatutLigneCotisation.ENCAISSE));
        creances(
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)),
                creance(TypeDocumentCreance.PENALITE, 200L, 5_000, DEBUT.minusDays(10)));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                new SelectionArrete(null, Set.of()));

        assertThat(decomptes.get(0).getTotalCompense()).isEqualByComparingTo("0");
        assertThat(decomptes.get(0).getNet()).isEqualByComparingTo("2000");
        // 8 000 dus, rien de compensé : c'est bien 8 000 qui restent à la charge
        // du chauffeur, quel que soit ce que la sélection a écarté.
        assertThat(decomptes.get(0).getReliquat()).isEqualByComparingTo("8000");
    }

    @Test
    @DisplayName("Une sélection sans aucune créance ne compense rien")
    void selection_sans_creance() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                new SelectionArrete(null, Set.of()));

        assertThat(decomptes.get(0).getTotalCompense()).isEqualByComparingTo("0");
        assertThat(decomptes.get(0).getNet()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("La période demandée est transmise au filtre des cotisations")
    void periode_transmise() {
        useCase.calculer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        org.mockito.ArgumentCaptor<LigneCotisationFiltres> capture =
                org.mockito.ArgumentCaptor.forClass(LigneCotisationFiltres.class);
        org.mockito.Mockito.verify(ligneCotisationRepository).findByCriteres(capture.capture());

        assertThat(capture.getValue().getChauffeurId()).isEqualTo(CHAUFFEUR);
        assertThat(capture.getValue().getDateDebut()).isEqualTo(DEBUT);
        assertThat(capture.getValue().getDateFin()).isEqualTo(FIN);
    }

    @Test
    @DisplayName("Un chauffeur sans fonds ni créance ne figure pas au décompte")
    void decompte_vide_ecarte() {
        assertThat(useCase.calculer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN)).isEmpty();
    }

    @Test
    @DisplayName("Un chauffeur inconnu du référentiel garde un libellé lisible")
    void nom_de_repli() {
        when(chauffeurRepository.findById(CHAUFFEUR)).thenReturn(Optional.empty());
        LigneCotisation cotisation = cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE);
        cotisation.setChauffeurNom("Konan B.");
        cotisations(cotisation);

        assertThat(calculerChauffeur().getChauffeurNom()).isEqualTo("Konan B.");
    }

    @Test
    @DisplayName("Sans aucun nom disponible, le décompte affiche l'identifiant")
    void nom_de_dernier_recours() {
        when(chauffeurRepository.findById(CHAUFFEUR)).thenReturn(Optional.empty());
        cotisations(cotisation(1L, 1_000, StatutLigneCotisation.ENCAISSE));

        assertThat(calculerChauffeur().getChauffeurNom()).isEqualTo("Chauffeur #1");
    }

    // ── Mutualisation du fonds par véhicule ─────────────────────────────────

    @Test
    @DisplayName("Sur un véhicule, le fonds d'un chauffeur éteint la dette d'un autre")
    void vehicule_le_fonds_de_lun_eteint_la_dette_de_lautre() {
        // Aya a déposé 10 000 et ne doit rien ; Ibrahim doit 6 000 et n'a rien
        // déposé. Le véhicule est une caisse commune : le dépôt d'Aya solde la
        // dette d'Ibrahim, et Aya ne repart qu'avec les 4 000 qui restent.
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(creanceDe(AUTRE, 100L, 6_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        DecompteBeneficiaire aya = decompteDe(decomptes, CHAUFFEUR);
        assertThat(aya.getFond()).isEqualByComparingTo("10000");
        assertThat(aya.getTotalCompense()).isEqualByComparingTo("6000");
        assertThat(aya.getNet()).isEqualByComparingTo("4000");
        // Aya ne doit rien : le reliquat ne porte que sur ses propres créances.
        assertThat(aya.getReliquat()).isEqualByComparingTo("0");

        // Ibrahim reste à l'écran : sa dette est soldée, mais c'est précisément
        // ce que l'arrêté fait — la faire disparaître le ferait valider à
        // l'aveugle. Il ne touche rien et ne doit plus rien.
        DecompteBeneficiaire ibrahim = decompteDe(decomptes, AUTRE);
        assertThat(ibrahim.getFond()).isEqualByComparingTo("0");
        assertThat(ibrahim.getNet()).isEqualByComparingTo("0");
        assertThat(ibrahim.getReliquat()).isEqualByComparingTo("0");
        assertThat(ibrahim.getCompenseSurSesCreances()).isEqualByComparingTo("6000");
    }

    @Test
    @DisplayName("Chacun éteint d'abord ses propres créances, avant de financer celles des autres")
    void vehicule_ses_creances_avant_celles_des_autres() {
        // La créance d'Ibrahim est la plus ancienne : sans la règle « chacun
        // d'abord », l'antériorité la ferait payer avant celle d'Aya, qui
        // repartirait débitrice tout en ayant déposé de quoi se solder.
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(
                creanceDe(AUTRE, 100L, 5_000, DEBUT.minusDays(30)),
                creanceDe(CHAUFFEUR, 200L, 8_000, DEBUT.minusDays(5)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        DecompteBeneficiaire aya = decompteDe(decomptes, CHAUFFEUR);
        // 8 000 sur sa propre dette, puis les 2 000 restants sur celle d'Ibrahim.
        assertThat(aya.getTotalCompense()).isEqualByComparingTo("10000");
        assertThat(aya.getNet()).isEqualByComparingTo("0");
        assertThat(aya.getReliquat()).isEqualByComparingTo("0");

        DecompteBeneficiaire ibrahim = decompteDe(decomptes, AUTRE);
        assertThat(ibrahim.getFond()).isEqualByComparingTo("0");
        assertThat(ibrahim.getTotalCompense()).isEqualByComparingTo("0");
        assertThat(ibrahim.getReliquat()).isEqualByComparingTo("3000");
    }

    @Test
    @DisplayName("Le fonds disponible va d'abord à la plus ancienne dette du véhicule")
    void vehicule_mutualisation_par_anteriorite() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 5_000));
        creancesDuVehicule(
                creanceDe(TROISIEME, 300L, 4_000, DEBUT.minusDays(10)),
                creanceDe(AUTRE, 100L, 4_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        // La dette d'Ibrahim (J-30) passe avant celle de Salif (J-10), quel que
        // soit l'ordre dans lequel la vue les a rendues.
        assertThat(decompteDe(decomptes, AUTRE).getReliquat()).isEqualByComparingTo("0");
        assertThat(decompteDe(decomptes, TROISIEME).getReliquat()).isEqualByComparingTo("3000");
        assertThat(decompteDe(decomptes, CHAUFFEUR).getTotalCompense()).isEqualByComparingTo("5000");
    }

    @Test
    @DisplayName("Un arrêté par chauffeur ne touche pas au fonds ni aux dettes des autres")
    void chauffeur_pas_de_mutualisation() {
        // Mêmes données que la mutualisation, mais l'arrêté porte sur Aya seule :
        // son dépôt lui revient entier, la dette d'Ibrahim ne la regarde pas.
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(creanceDe(AUTRE, 100L, 6_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        assertThat(decomptes).hasSize(1);
        DecompteBeneficiaire aya = decomptes.get(0);
        assertThat(aya.getTotalCompense()).isEqualByComparingTo("0");
        assertThat(aya.getNet()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("Une créance décochée n'est pas financée par le fonds d'un autre")
    void vehicule_mutualisation_respecte_la_selection() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(creanceDe(AUTRE, 100L, 6_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN,
                new SelectionArrete(null, Set.of()));

        assertThat(decompteDe(decomptes, CHAUFFEUR).getNet()).isEqualByComparingTo("10000");
        assertThat(decompteDe(decomptes, AUTRE).getReliquat()).isEqualByComparingTo("6000");
    }

    @Test
    @DisplayName("L'aperçu montre la créance couverte par le fonds d'un autre chauffeur")
    void apercu_creance_couverte_par_un_autre() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(creanceDe(AUTRE, 100L, 6_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        // La ligne existe et porte ce qui l'éteint, alors qu'aucun franc ne
        // vient de son propre titulaire : c'est ce montant, et non l'allocation
        // du seul débiteur, qui dit à l'écran que la dette est soldée.
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .singleElement()
                .extracting(LigneArrete::getChauffeurId, LigneArrete::getMontant,
                        LigneArrete::getRestant)
                .containsExactly(AUTRE, BigDecimal.valueOf(6_000), BigDecimal.valueOf(6_000));
    }

    // ── Dettes du véhicule ──────────────────────────────────────────────────

    @Test
    @DisplayName("Le fonds commun paie la contravention du véhicule et les dettes propres")
    void vehicule_dette_du_vehicule_payee_par_le_fonds_commun() {
        // La contravention non rattachée est la plus ancienne ; Aya solde
        // d'abord sa propre recette, puis le reste de son dépôt passe au véhicule.
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(
                detteDuVehicule(900L, 4_000, DEBUT.minusDays(30)),
                creanceDe(CHAUFFEUR, 200L, 3_000, DEBUT.minusDays(5)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(decomptes).hasSize(1);
        DecompteBeneficiaire aya = decomptes.get(0);
        assertThat(aya.getTotalCompense()).isEqualByComparingTo("7000");
        assertThat(aya.getNet()).isEqualByComparingTo("3000");
        // La dette du véhicule n'est pas la sienne : elle ne pèse jamais sur son reliquat.
        assertThat(aya.getReliquat()).isEqualByComparingTo("0");
        assertThat(CalculerCompteCourantUseCase.compensationsCumulees(decomptes))
                .extracting(a -> a.getCreance().getDocumentId(), a -> a.getMontant())
                .containsExactlyInAnyOrder(
                        tuple(900L, BigDecimal.valueOf(4_000)),
                        tuple(200L, BigDecimal.valueOf(3_000)));
    }

    @Test
    @DisplayName("Un arrêté par chauffeur ne paie pas les dettes du véhicule")
    void chauffeur_ignore_la_dette_du_vehicule() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(detteDuVehicule(900L, 4_000, DEBUT.minusDays(30)));

        DecompteBeneficiaire aya = calculerChauffeur();

        assertThat(aya.getTotalCompense()).isEqualByComparingTo("0");
        assertThat(aya.getNet()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("Une dette du véhicule décochée reste due et ne réduit pas le net")
    void vehicule_dette_du_vehicule_decochee() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(detteDuVehicule(900L, 4_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN,
                new SelectionArrete(null, Set.of()));

        assertThat(decompteDe(decomptes, CHAUFFEUR).getNet()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("L'aperçu montre la dette du véhicule sans débiteur, avec la part imputée")
    void apercu_dette_du_vehicule() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 2_500));
        creancesDuVehicule(detteDuVehicule(900L, 4_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .singleElement()
                .extracting(LigneArrete::getChauffeurId, LigneArrete::getMontant,
                        LigneArrete::getRestant)
                .containsExactly(null, BigDecimal.valueOf(2_500), BigDecimal.valueOf(4_000));
    }

    @Test
    @DisplayName("Une dette collective se partage à parts égales, au franc près")
    void dette_collective_partagee_a_parts_egales() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000), cotisationDe(AUTRE, 2L, 12_000));
        creancesDuVehicule(detteDuVehicule(900L, 4_001, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(decompteDe(decomptes, CHAUFFEUR).partDettesCollectives()).isEqualByComparingTo("2000");
        assertThat(decompteDe(decomptes, AUTRE).partDettesCollectives()).isEqualByComparingTo("2001");
        // Une seule écriture pour le document, quel que soit le nombre de payeurs.
        assertThat(CalculerCompteCourantUseCase.compensationsCumulees(decomptes)).singleElement()
                .satisfies(a -> assertThat(a.getMontant()).isEqualByComparingTo("4001"));
    }

    @Test
    @DisplayName("Celui qui ne peut pas couvrir sa part donne ce qu'il a, l'autre complète")
    void dette_collective_part_insuffisante() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000), cotisationDe(AUTRE, 2L, 1_000));
        creancesDuVehicule(detteDuVehicule(900L, 6_000, DEBUT.minusDays(30)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(decompteDe(decomptes, AUTRE).getNet()).isEqualByComparingTo("0");
        assertThat(decompteDe(decomptes, CHAUFFEUR).partDettesCollectives()).isEqualByComparingTo("5000");
        assertThat(decompteDe(decomptes, CHAUFFEUR).getNet()).isEqualByComparingTo("5000");
    }

    @Test
    @DisplayName("Les dettes collectives passent avant les dettes propres des collègues")
    void dette_collective_avant_les_dettes_des_autres() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 5_000));
        creancesDuVehicule(
                creanceDe(AUTRE, 100L, 4_000, DEBUT.minusDays(40)),
                detteDuVehicule(900L, 3_000, DEBUT.minusDays(5)));

        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN);

        assertThat(decompteDe(decomptes, CHAUFFEUR).partDettesCollectives()).isEqualByComparingTo("3000");
        assertThat(decompteDe(decomptes, AUTRE).getReliquat()).isEqualByComparingTo("2000");
    }

    @Test
    @DisplayName("Les dettes antérieures d'abord, puis les collectives, enfin les individuelles")
    void ordre_de_reglement() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(
                creanceDe(CHAUFFEUR, 100L, 3_000, DEBUT.minusDays(10)),
                // Plus ancienne que la contravention, mais individuelle du mois : servie après.
                creanceDe(CHAUFFEUR, 200L, 5_000, DEBUT.plusDays(1)),
                detteDuVehicule(900L, 4_000, DEBUT.plusDays(5)),
                detteDuVehicule(901L, 1_000, DEBUT.minusDays(2)));

        // Période ouverte très large : l'antériorité se juge sur le mois des cotisations.
        List<DecompteBeneficiaire> decomptes = useCase.calculer(
                PerimetreArrete.VEHICULE, VEHICULE, LocalDate.of(2000, 1, 1), FIN);

        assertThat(decompteDe(decomptes, CHAUFFEUR).getAllocations())
                .extracting(a -> a.getCreance().getDocumentId(), a -> a.getMontant().intValue())
                .containsExactly(tuple(100L, 3_000), tuple(901L, 1_000), tuple(900L, 4_000), tuple(200L, 2_000));
    }

    @Test
    @DisplayName("Les dettes postérieures à l'arrêté n'y entrent pas, même avec du fonds disponible")
    void dettes_posterieures_exclues() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(
                creanceDe(CHAUFFEUR, 100L, 3_000, FIN),
                creanceDe(CHAUFFEUR, 200L, 2_000, FIN.plusDays(1)),
                creanceDe(AUTRE, 300L, 1_000, FIN.plusDays(1)),
                detteDuVehicule(900L, 4_000, FIN.plusDays(2)));

        // « Tout le fonds » : la fin se lit sur le dernier mois de cotisations, pas sur 2100.
        LocalDate finLarge = LocalDate.of(2100, 12, 31);
        List<DecompteBeneficiaire> decomptes =
                useCase.calculer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, finLarge);
        assertThat(decomptes).singleElement().satisfies(d -> {
            assertThat(d.getTotalCompense()).isEqualByComparingTo("3000");
            assertThat(d.getNet()).isEqualByComparingTo("7000");
            assertThat(d.getReliquat()).isEqualByComparingTo("0");
        });

        ArreteCompte apercu = useCase.construireApercu(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, finLarge);
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .extracting(LigneArrete::getDocumentId).containsExactly(100L);
        assertThat(apercu.getDettesRestantes()).isEmpty();
    }

    @Test
    @DisplayName("Un arrêté par chauffeur rappelle les dettes collectives sans les déduire")
    void chauffeur_rappel_des_dettes_collectives() {
        cotisationsDuVehicule(cotisationDe(CHAUFFEUR, 1L, 10_000));
        creancesDuVehicule(detteDuVehicule(900L, 4_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        assertThat(apercu.getReglements()).singleElement()
                .satisfies(r -> assertThat(r.getMontantNet()).isEqualByComparingTo("10000"));
        assertThat(apercu.getLignes()).noneMatch(l -> l.getSens() == SensArrete.DEBIT);
        assertThat(apercu.getDettesRestantes()).singleElement()
                .satisfies(d -> {
                    assertThat(d.getChauffeurId()).isNull();
                    assertThat(d.getReste()).isEqualByComparingTo("4000");
                });
    }

    // ── Aperçu ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("L'aperçu porte les cotisations au crédit et les compensations au débit")
    void apercu_sens_des_lignes() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        assertThat(apercu.getId()).isNull(); // aperçu non persisté
        assertThat(apercu.getPerimetre()).isEqualTo(PerimetreArrete.CHAUFFEUR);
        assertThat(apercu.getPeriodeDebut()).isEqualTo(DEBUT);
        assertThat(apercu.getPeriodeFin()).isEqualTo(FIN);

        assertThat(apercu.getLignes()).hasSize(2);
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.CREDIT)
                .singleElement().extracting(LigneArrete::getMontant)
                .isEqualTo(BigDecimal.valueOf(10_000));
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .singleElement().extracting(LigneArrete::getMontant)
                .isEqualTo(BigDecimal.valueOf(3_000));
    }

    @Test
    @DisplayName("Chaque ligne de l'aperçu porte le jour de son document")
    void apercu_date_des_lignes() {
        LocalDate jourCreance = DEBUT.minusDays(30);
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, jourCreance));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        // C'est ce que l'écran met à la place de l'identifiant du document :
        // deux cotisations du même montant ne se distinguent que par leur jour.
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.CREDIT)
                .singleElement().extracting(LigneArrete::getDateDocument)
                .isEqualTo(DEBUT.plusDays(3));
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .singleElement().extracting(LigneArrete::getDateDocument)
                .isEqualTo(jourCreance);
    }

    @Test
    @DisplayName("L'aperçu récapitule le règlement par bénéficiaire")
    void apercu_reglement() {
        cotisations(cotisation(1L, 10_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        assertThat(apercu.getReglements()).singleElement().satisfies(r -> {
            assertThat(r.getChauffeurId()).isEqualTo(CHAUFFEUR);
            assertThat(r.getChauffeurNom()).isEqualTo("Aya Kouassi");
            assertThat(r.getTotalCotisations()).isEqualByComparingTo("10000");
            assertThat(r.getTotalCreancesCompensees()).isEqualByComparingTo("3000");
            assertThat(r.getMontantNet()).isEqualByComparingTo("7000");
            assertThat(r.getReliquatReporte()).isEqualByComparingTo("0");
        });
    }

    @Test
    @DisplayName("L'aperçu montre aussi les créances que le fonds ne couvre pas")
    void apercu_creances_non_couvertes() {
        // Fonds 5 000 face à 4 000 + 3 000 : la seconde créance n'est éteinte
        // qu'à hauteur de 1 000, et rien ne va à la troisième.
        cotisations(cotisation(1L, 5_000, StatutLigneCotisation.ENCAISSE));
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 4_000, DEBUT.minusDays(30)),
                creance(TypeDocumentCreance.RECETTE, 101L, 3_000, DEBUT.minusDays(20)),
                creance(TypeDocumentCreance.PENALITE, 102L, 2_000, DEBUT.minusDays(10)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        // Les trois créances figurent, y compris celle qu'aucun franc n'atteint :
        // sans elle, l'écran laisserait valider sans montrer ce qui reste dû.
        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .hasSize(3)
                .extracting(LigneArrete::getDocumentId, LigneArrete::getMontant, LigneArrete::getRestant)
                .containsExactly(
                        org.assertj.core.api.Assertions.tuple(100L, BigDecimal.valueOf(4_000), BigDecimal.valueOf(4_000)),
                        org.assertj.core.api.Assertions.tuple(101L, BigDecimal.valueOf(1_000), BigDecimal.valueOf(3_000)),
                        org.assertj.core.api.Assertions.tuple(102L, BigDecimal.ZERO, BigDecimal.valueOf(2_000)));
    }

    @Test
    @DisplayName("Chaque créance de l'aperçu porte le montant d'origine du document")
    void apercu_montant_du_des_creances() {
        // Une recette de 21 000 déjà encaissée à 15 000 : l'écran l'annonce
        // pour 21 000 et ne réclame que les 6 000 qui restent. Sans ce champ il
        // ne disposait que de la part compensée, et faisait passer la recette
        // attendue pour ce que l'arrêté en éteint.
        cotisations(cotisation(1L, 4_000, StatutLigneCotisation.ENCAISSE));
        creances(creancePartielle(100L, 21_000, 15_000, DEBUT.minusDays(30)));

        ArreteCompte apercu = useCase.construireApercu(
                PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN);

        assertThat(apercu.getLignes()).filteredOn(l -> l.getSens() == SensArrete.DEBIT)
                .singleElement()
                .extracting(LigneArrete::getMontantDu, LigneArrete::getRestant,
                        LigneArrete::getMontant)
                .containsExactly(BigDecimal.valueOf(21_000), BigDecimal.valueOf(6_000),
                        BigDecimal.valueOf(4_000));
    }

    @Test
    @DisplayName("Le décompte distingue ce qu'il y a à montrer de ce qu'il y a à écrire")
    void reliquat_seul_ne_vaut_pas_matiere_a_arreter() {
        // Aucune cotisation encaissée, une créance ouverte : il y a bien quelque
        // chose à afficher — le chauffeur reste débiteur — mais rien à enregistrer.
        creances(creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)));

        DecompteBeneficiaire decompte = calculerChauffeur();

        assertThat(decompte.estNonVide()).isTrue();
        assertThat(decompte.aMatiereAArreter()).isFalse();
    }

    @Test
    @DisplayName("Simulation : seules les lignes cochées et les compensations figurent, période resserrée au mois")
    void simulation_restreinte_a_la_selection() {
        cotisations(cotisation(1L, 6_000, StatutLigneCotisation.ENCAISSE),
                cotisation(2L, 4_000, StatutLigneCotisation.ENCAISSE));
        creances(
                creance(TypeDocumentCreance.RECETTE, 100L, 3_000, DEBUT.minusDays(30)),
                creance(TypeDocumentCreance.PENALITE, 200L, 5_000, DEBUT.minusDays(10)));

        ArreteCompte arrete = useCase.simuler(PerimetreArrete.CHAUFFEUR, CHAUFFEUR,
                LocalDate.of(2000, 1, 1), LocalDate.of(2100, 12, 31),
                new SelectionArrete(Set.of(1L), Set.of(
                        new SelectionArrete.CreanceKey(TypeDocumentCreance.PENALITE, 200L))));

        assertThat(arrete.getId()).isNull();
        assertThat(arrete.getLignes())
                .extracting(LigneArrete::getDocument, LigneArrete::getDocumentId, LigneArrete::getSens)
                .containsExactly(
                        tuple(TypeDocumentCreance.COTISATION, 1L, SensArrete.CREDIT),
                        tuple(TypeDocumentCreance.PENALITE, 200L, SensArrete.DEBIT));
        assertThat(arrete.getReglements().get(0).getMontantNet()).isEqualByComparingTo("1000");
        // La recette décochée reste due : elle figure au reste dû du décompte.
        assertThat(arrete.getDettesRestantes()).extracting(d -> d.getDocumentId()).containsExactly(100L);
        assertThat(arrete.getPeriodeDebut()).isEqualTo(DEBUT);
        assertThat(arrete.getPeriodeFin()).isEqualTo(FIN);
    }
}
