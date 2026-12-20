package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.StatutArrete;
import com.tmk.vtcmanager.application.domain.chauffeur.Chauffeur;
import com.tmk.vtcmanager.application.domain.cotisation.LigneCotisation;
import com.tmk.vtcmanager.application.domain.cotisation.LigneCotisationFiltres;
import com.tmk.vtcmanager.application.domain.cotisation.StatutLigneCotisation;
import com.tmk.vtcmanager.application.domain.finance.LigneCreance;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.operation.CategorieOperation;
import com.tmk.vtcmanager.application.domain.operation.ModePaiement;
import com.tmk.vtcmanager.application.domain.operation.OperationFinanciere;
import com.tmk.vtcmanager.application.domain.operation.TypeOperation;
import com.tmk.vtcmanager.application.ports.persistence.ArreteCompteRepository;
import com.tmk.vtcmanager.application.ports.persistence.CategorieOperationRepository;
import com.tmk.vtcmanager.application.ports.persistence.ChauffeurRepository;
import com.tmk.vtcmanager.application.ports.persistence.ContraventionRepository;
import com.tmk.vtcmanager.application.ports.persistence.CreanceRepository;
import com.tmk.vtcmanager.application.ports.persistence.EncaissementPenaliteRepository;
import com.tmk.vtcmanager.application.ports.persistence.EncaissementRepository;
import com.tmk.vtcmanager.application.ports.persistence.LigneCotisationRepository;
import com.tmk.vtcmanager.application.ports.persistence.LignePenaliteRepository;
import com.tmk.vtcmanager.application.ports.persistence.LigneRecetteRepository;
import com.tmk.vtcmanager.application.ports.persistence.OperationFinanciereRepository;
import com.tmk.vtcmanager.application.exception.CaisseCreditriceException;
import com.tmk.vtcmanager.application.domain.tresorerie.TypeCompteTresorerie;
import com.tmk.vtcmanager.application.services.CompteTresorerieResolver;
import com.tmk.vtcmanager.application.services.CaisseClotureeGuard;
import com.tmk.vtcmanager.application.services.CaisseCreditriceGuard;
import com.tmk.vtcmanager.application.services.PeriodeClotureeGuard;
import com.tmk.vtcmanager.application.services.SequenceReferenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Invariant d'arrêté de compte : le fonds de cotisation compense les créances
 * par des opérations <b>cash-neutres</b> (compte de trésorerie null) et seul le
 * net positif est décaissé sur un compte réel.
 */
class ArreterCompteUseCaseTest {

    private LigneCotisationRepository ligneCotisationRepository;
    private LigneRecetteRepository ligneRecetteRepository;
    private EncaissementRepository encaissementRepository;
    private LignePenaliteRepository lignePenaliteRepository;
    private EncaissementPenaliteRepository encaissementPenaliteRepository;
    private ContraventionRepository contraventionRepository;
    private OperationFinanciereRepository operationFinanciereRepository;
    private CategorieOperationRepository categorieOperationRepository;
    private CreanceRepository creanceRepository;
    private ChauffeurRepository chauffeurRepository;
    private ArreteCompteRepository arreteCompteRepository;
    private CompteTresorerieResolver compteTresorerieResolver;
    private PeriodeClotureeGuard periodeClotureeGuard;
    private SequenceReferenceService sequenceReferenceService;
    private CaisseClotureeGuard caisseClotureeGuard;
    private CaisseCreditriceGuard caisseCreditriceGuard;

    private ArreterCompteUseCase useCase;

    private static final Long CHAUFFEUR = 1L;
    private static final Long VEHICULE = 10L;
    private static final LocalDate DEBUT = LocalDate.of(2026, 6, 1);
    private static final LocalDate FIN = LocalDate.of(2026, 6, 30);

    @BeforeEach
    void setUp() {
        ligneCotisationRepository = mock(LigneCotisationRepository.class);
        ligneRecetteRepository = mock(LigneRecetteRepository.class);
        encaissementRepository = mock(EncaissementRepository.class);
        lignePenaliteRepository = mock(LignePenaliteRepository.class);
        encaissementPenaliteRepository = mock(EncaissementPenaliteRepository.class);
        contraventionRepository = mock(ContraventionRepository.class);
        operationFinanciereRepository = mock(OperationFinanciereRepository.class);
        categorieOperationRepository = mock(CategorieOperationRepository.class);
        creanceRepository = mock(CreanceRepository.class);
        chauffeurRepository = mock(ChauffeurRepository.class);
        arreteCompteRepository = mock(ArreteCompteRepository.class);
        compteTresorerieResolver = mock(CompteTresorerieResolver.class);
        periodeClotureeGuard = mock(PeriodeClotureeGuard.class);
        sequenceReferenceService = mock(SequenceReferenceService.class);
        // Aucune caisse clôturée dans ces scénarios : le garde-fou laisse passer.
        caisseClotureeGuard = mock(CaisseClotureeGuard.class);
        caisseCreditriceGuard = mock(CaisseCreditriceGuard.class);
        // Numérotation déterministe : les assertions portent sur les montants,
        // pas sur la référence exacte.
        when(sequenceReferenceService.suivante(any(SequenceReferenceService.Journal.class)))
                .thenReturn("ARR-2026-000001");

        CalculerCompteCourantUseCase calculer = new CalculerCompteCourantUseCase(
                ligneCotisationRepository, creanceRepository, chauffeurRepository,
                mock(com.tmk.vtcmanager.application.ports.persistence.VehiculeRepository.class),
                arreteCompteRepository);
        useCase = new ArreterCompteUseCase(calculer, arreteCompteRepository, ligneCotisationRepository,
                ligneRecetteRepository, encaissementRepository, lignePenaliteRepository,
                encaissementPenaliteRepository, contraventionRepository, operationFinanciereRepository,
                categorieOperationRepository, compteTresorerieResolver, periodeClotureeGuard,
                sequenceReferenceService, caisseClotureeGuard, caisseCreditriceGuard);

        // Catégorie renvoyée avec le code demandé (pour assertions).
        when(categorieOperationRepository.findByCode(anyString()))
                .thenAnswer(inv -> Optional.of(CategorieOperation.builder().code(inv.getArgument(0)).build()));
        // Opérations : id auto-attribué à la sauvegarde.
        when(operationFinanciereRepository.save(any(OperationFinanciere.class)))
                .thenAnswer(inv -> {
                    OperationFinanciere op = inv.getArgument(0);
                    if (op.getId() == null) op.setId(999L);
                    return op;
                });
        when(encaissementRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(chauffeurRepository.findById(CHAUFFEUR)).thenReturn(Optional.of(
                Chauffeur.builder().id(CHAUFFEUR).nom("Kone").prenom("Ali").build()));
        when(arreteCompteRepository.enregistrerEntete(any(ArreteCompte.class)))
                .thenAnswer(inv -> { ArreteCompte a = inv.getArgument(0); a.setId(1L); return a; });
        when(arreteCompteRepository.findById(1L)).thenReturn(Optional.of(
                ArreteCompte.builder().id(1L).perimetre(PerimetreArrete.CHAUFFEUR)
                        .statut(StatutArrete.VALIDE).build()));
    }

    private LigneCotisation cotisation(BigDecimal encaisse) {
        return cotisation(100L, encaisse);
    }

    private LigneCotisation cotisation(Long id, BigDecimal encaisse) {
        return cotisation(id, LocalDate.of(2026, 6, 15), encaisse);
    }

    private LigneCotisation cotisation(Long id, LocalDate jour, BigDecimal encaisse) {
        return LigneCotisation.builder()
                .id(id).vehiculeId(VEHICULE).chauffeurId(CHAUFFEUR)
                .dateCotisation(jour).nomCotisation("Entretien")
                .montantDu(encaisse).montantEncaisse(encaisse)
                .statut(StatutLigneCotisation.ENCAISSE).build();
    }

    private LigneCreance recette(Long id, BigDecimal restant) {
        return LigneCreance.builder()
                .document(TypeDocumentCreance.RECETTE).documentId(id)
                .vehiculeId(VEHICULE).chauffeurId(CHAUFFEUR)
                .dateReference(LocalDate.of(2026, 6, 10))
                .montantDu(restant).montantRegle(BigDecimal.ZERO).restant(restant).build();
    }

    /** La part rendue est vérifiée numériquement : BigDecimal.equals compare aussi l'échelle. */
    private void verifieRestitution(Long ligneId, Long arreteId, String montant) {
        verify(ligneCotisationRepository).marquerRestituee(eq(ligneId), eq(arreteId),
                argThat(m -> m != null && m.compareTo(new BigDecimal(montant)) == 0));
    }

    @Test
    void net_positif_compense_cash_neutre_et_decaisse_le_net() {
        // Fonds 100, une recette due 30 → net 70.
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(100))));
        when(creanceRepository.getLignesCreance(CHAUFFEUR))
                .thenReturn(List.of(recette(200L, BigDecimal.valueOf(30))));
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        ArgumentCaptor<OperationFinanciere> ops = ArgumentCaptor.forClass(OperationFinanciere.class);
        verify(operationFinanciereRepository, org.mockito.Mockito.times(2)).save(ops.capture());

        OperationFinanciere compensation = ops.getAllValues().stream()
                .filter(o -> "ENCAISSEMENT_RECETTES".equals(o.getCategorie().getCode())).findFirst().orElseThrow();
        assertThat(compensation.getCompteTresorerieId()).isNull(); // cash-neutre
        assertThat(compensation.getMontant()).isEqualByComparingTo("30");
        assertThat(compensation.getTypeOperation()).isEqualTo(TypeOperation.REVENU);

        OperationFinanciere decaissement = ops.getAllValues().stream()
                .filter(o -> "RESTITUTION_COTISATIONS".equals(o.getCategorie().getCode())).findFirst().orElseThrow();
        assertThat(decaissement.getCompteTresorerieId()).isEqualTo(5L); // compte réel
        assertThat(decaissement.getMontant()).isEqualByComparingTo("70");
        assertThat(decaissement.getTypeOperation()).isEqualTo(TypeOperation.DEPENSE);

        verify(ligneRecetteRepository).recalculerDepuisEncaissements(200L);
        verifieRestitution(100L, 1L, "100");

        ArgumentCaptor<List<ReglementArrete>> reglements = ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerReglements(reglements.capture());
        ReglementArrete r = reglements.getValue().get(0);
        assertThat(r.getMontantNet()).isEqualByComparingTo("70");
        assertThat(r.getTotalCreancesCompensees()).isEqualByComparingTo("30");
        assertThat(r.getReliquatReporte()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("L'arrêté consigne les dettes qu'il laisse ouvertes jusqu'à la fin de période")
    void dettes_restantes_enregistrees() {
        // Fonds 40 : la recette 200 (30) est soldée, la 201 (50) entamée de 10.
        // La 202, postérieure à la période, n'est pas un report de CETTE période.
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(40))));
        LigneCreance posterieure = recette(202L, BigDecimal.valueOf(20));
        posterieure.setDateReference(FIN.plusDays(3));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(
                recette(200L, BigDecimal.valueOf(30)),
                recette(201L, BigDecimal.valueOf(50)),
                posterieure));

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        ArgumentCaptor<List<DetteRestanteArrete>> dettes = ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerDettesRestantes(dettes.capture());
        assertThat(dettes.getValue()).singleElement().satisfies(d -> {
            assertThat(d.getDocumentId()).isEqualTo(201L);
            assertThat(d.getArreteId()).isEqualTo(1L);
            assertThat(d.getReste()).isEqualByComparingTo("40");
            assertThat(d.getMontantDu()).isEqualByComparingTo("50");
        });
    }

    @Test
    void selection_partielle_ne_restitue_que_les_lignes_choisies() {
        // Deux cotisations (100, 40) et deux recettes (30, 50). Sélection : cotisation 100
        // seule + recette 201 seule → fonds 100, compensé 50, net 50. Le reste intact.
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(
                cotisation(100L, BigDecimal.valueOf(100)),
                cotisation(101L, BigDecimal.valueOf(40))));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(
                recette(200L, BigDecimal.valueOf(30)),
                recette(201L, BigDecimal.valueOf(50))));
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        SelectionArrete selection = new SelectionArrete(
                java.util.Set.of(100L),
                java.util.Set.of(new SelectionArrete.CreanceKey(TypeDocumentCreance.RECETTE, 201L)));

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null, selection);

        ArgumentCaptor<OperationFinanciere> ops = ArgumentCaptor.forClass(OperationFinanciere.class);
        verify(operationFinanciereRepository, org.mockito.Mockito.times(2)).save(ops.capture());

        OperationFinanciere compensation = ops.getAllValues().stream()
                .filter(o -> "ENCAISSEMENT_RECETTES".equals(o.getCategorie().getCode())).findFirst().orElseThrow();
        assertThat(compensation.getMontant()).isEqualByComparingTo("50"); // recette 201 uniquement
        assertThat(compensation.getCompteTresorerieId()).isNull();

        OperationFinanciere decaissement = ops.getAllValues().stream()
                .filter(o -> "RESTITUTION_COTISATIONS".equals(o.getCategorie().getCode())).findFirst().orElseThrow();
        assertThat(decaissement.getMontant()).isEqualByComparingTo("50"); // net = 100 − 50

        // Seules les lignes sélectionnées bougent.
        verify(ligneRecetteRepository).recalculerDepuisEncaissements(201L);
        verify(ligneRecetteRepository, never()).recalculerDepuisEncaissements(200L);
        verifieRestitution(100L, 1L, "100");
        verify(ligneCotisationRepository, never()).marquerRestituee(eq(101L), anyLong(), any());
    }

    private LigneCotisation ouverte(Long id, String du, String encaisse, String restitue) {
        BigDecimal enc = new BigDecimal(encaisse);
        return LigneCotisation.builder()
                .id(id).vehiculeId(VEHICULE).chauffeurId(CHAUFFEUR)
                .dateCotisation(LocalDate.of(2026, 6, 20)).nomCotisation("Entretien")
                .montantDu(new BigDecimal(du)).montantEncaisse(enc)
                .montantRestitue(new BigDecimal(restitue))
                .statut(enc.signum() == 0 ? StatutLigneCotisation.EN_ATTENTE
                        : StatutLigneCotisation.PARTIELLEMENT_ENCAISSE)
                .build();
    }

    @Test
    @DisplayName("Le compte arrêté, les cotisations ouvertes de la période sont annulées")
    void annule_les_cotisations_ouvertes_de_la_periode() {
        // 100 encaissée (rendue) ; 101 en attente ; 102 partielle déjà rendue ;
        // 103 partielle qui détient encore du fonds, écartée par la sélection.
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(
                cotisation(100L, BigDecimal.valueOf(100)),
                ouverte(101L, "100", "0", "0"),
                ouverte(102L, "100", "40", "40"),
                ouverte(103L, "100", "30", "0")));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of());
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null,
                new SelectionArrete(java.util.Set.of(100L), null));

        verify(ligneCotisationRepository).annulerParArrete(eq(101L), eq(1L), contains("ARR-2026-000001"));
        verify(ligneCotisationRepository).annulerParArrete(eq(102L), eq(1L), anyString());
        verify(ligneCotisationRepository, never()).annulerParArrete(eq(100L), anyLong(), anyString());
        verify(ligneCotisationRepository, never()).annulerParArrete(eq(103L), anyLong(), anyString());

        // Lues sur le périmètre de l'arrêté.
        ArgumentCaptor<com.tmk.vtcmanager.application.domain.cotisation.LigneCotisationFiltres> filtres =
                ArgumentCaptor.forClass(com.tmk.vtcmanager.application.domain.cotisation.LigneCotisationFiltres.class);
        verify(ligneCotisationRepository, org.mockito.Mockito.atLeastOnce()).findByCriteres(filtres.capture());
        assertThat(filtres.getAllValues()).anySatisfy(f -> {
            assertThat(f.getChauffeurId()).isEqualTo(CHAUFFEUR);
            assertThat(f.getVehiculeId()).isNull();
            assertThat(f.getDateFin()).isEqualTo(FIN);
        });
    }

    @Test
    @DisplayName("Une cotisation à moitié payée ne rend que ce qui a été encaissé")
    void restitution_partielle_ne_rend_que_le_fonds_detenu() {
        // Cotisation de 100 dont 40 encaissés : le fonds détenu vaut 40, pas 100.
        LigneCotisation partielle = LigneCotisation.builder()
                .id(100L).vehiculeId(VEHICULE).chauffeurId(CHAUFFEUR)
                .dateCotisation(LocalDate.of(2026, 6, 15)).nomCotisation("Entretien")
                .montantDu(BigDecimal.valueOf(100)).montantEncaisse(BigDecimal.valueOf(40))
                .statut(StatutLigneCotisation.PARTIELLEMENT_ENCAISSE).build();
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(partielle));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of());
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        verifieRestitution(100L, 1L, "40");

        ArgumentCaptor<List<ReglementArrete>> reglements = ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerReglements(reglements.capture());
        assertThat(reglements.getValue().get(0).getMontantNet()).isEqualByComparingTo("40");
    }

    @Test
    @DisplayName("Une cotisation déjà rendue en partie n'apporte plus que son solde")
    void cotisation_deja_entamee_ne_rend_que_le_reste() {
        LigneCotisation entamee = cotisation(100L, BigDecimal.valueOf(100));
        entamee.setMontantRestitue(BigDecimal.valueOf(60));
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(entamee));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of());
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        verifieRestitution(100L, 1L, "40");
    }

    @Test
    void solde_debiteur_reporte_le_reliquat_sans_decaisser() {
        // Fonds 100, créances 80 + 50 = 130 → net 0, reliquat 30.
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(100))));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of(
                recette(200L, BigDecimal.valueOf(80)),
                recette(201L, BigDecimal.valueOf(50))));

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        ArgumentCaptor<OperationFinanciere> ops = ArgumentCaptor.forClass(OperationFinanciere.class);
        verify(operationFinanciereRepository, org.mockito.Mockito.times(2)).save(ops.capture());
        // Aucune restitution : les 2 opérations sont des compensations cash-neutres.
        assertThat(ops.getAllValues())
                .allMatch(o -> "ENCAISSEMENT_RECETTES".equals(o.getCategorie().getCode()))
                .allMatch(o -> o.getCompteTresorerieId() == null);
        // Première créance compensée 80, seconde partielle 20 (fonds épuisé).
        assertThat(ops.getAllValues()).extracting(OperationFinanciere::getMontant)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(BigDecimal.valueOf(80), BigDecimal.valueOf(20));

        verify(compteTresorerieResolver, never()).resoudre(any(), any());

        ArgumentCaptor<List<ReglementArrete>> reglements = ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerReglements(reglements.capture());
        ReglementArrete r = reglements.getValue().get(0);
        assertThat(r.getMontantNet()).isEqualByComparingTo("0");
        assertThat(r.getReliquatReporte()).isEqualByComparingTo("30");
        verifieRestitution(100L, 1L, "100");
    }

    @Test
    @DisplayName("Un versement sans compte de trésorerie est refusé")
    void refuse_decaissement_sans_compte() {
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(100))));
        // Aucun compte désigné, aucun compte par défaut pour le mode : le
        // résolveur rend null. L'écriture sortirait alors d'aucune caisse.
        when(compteTresorerieResolver.resoudre(any(), any())).thenReturn(null);

        assertThatThrownBy(() -> useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("compte de trésorerie");

        verify(operationFinanciereRepository, never()).save(any());
        verify(arreteCompteRepository, never()).enregistrerReglements(any());
    }

    @Test
    @DisplayName("Sans fonds ni compensation, l'arrêté est refusé plutôt qu'enregistré à vide")
    void refuse_arrete_sans_matiere() {
        // Cas du second arrêté lancé sur la même période : les cotisations sont
        // déjà restituées, il ne reste que des créances qu'aucun fonds ne couvre.
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of());
        when(creanceRepository.getLignesCreance(CHAUFFEUR))
                .thenReturn(List.of(recette(200L, BigDecimal.valueOf(30))));

        assertThatThrownBy(() -> useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null))
                .isInstanceOf(IllegalArgumentException.class);

        verify(arreteCompteRepository, never()).enregistrerEntete(any());
        verify(arreteCompteRepository, never()).enregistrerReglements(any());
    }

    @Test
    @DisplayName("L'exécution prend le verrou qui la sérialise avec les autres arrêtés")
    void verrouille_avant_de_calculer() {
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(100))));
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        verify(arreteCompteRepository).verrouillerExecution();
    }

    @Test
    @DisplayName("La période enregistrée se resserre sur les mois des cotisations restituées, du 1er au dernier jour")
    void periode_resserree_sur_les_cotisations() {
        // L'utilisateur vide tout un compte courant : il demande « depuis
        // toujours ». Ce qui est archivé doit rester lisible.
        when(ligneCotisationRepository.findByCriteres(any())).thenReturn(List.of(
                cotisation(100L, LocalDate.of(2026, 3, 4), BigDecimal.valueOf(60)),
                cotisation(101L, LocalDate.of(2026, 5, 20), BigDecimal.valueOf(40))));
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR,
                LocalDate.of(2000, 1, 1), LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        ArgumentCaptor<ArreteCompte> entete = ArgumentCaptor.forClass(ArreteCompte.class);
        verify(arreteCompteRepository).enregistrerEntete(entete.capture());
        assertThat(entete.getValue().getPeriodeDebut()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(entete.getValue().getPeriodeFin()).isEqualTo(LocalDate.of(2026, 5, 31));
    }

    @Test
    @DisplayName("Le solde est éprouvé sur le total à verser, pas chauffeur par chauffeur")
    void refuse_si_la_caisse_ne_couvre_pas_le_cumul() {
        // Un véhicule, deux chauffeurs, 60 chacun. La caisse en détient 100 :
        // chaque versement passerait isolément, leur somme non. Contrôler
        // séparément aurait laissé écrire le premier avant d'échouer sur le
        // second, et le message aurait parlé d'un solde déjà entamé.
        LigneCotisation aliCotisation = cotisation(100L, BigDecimal.valueOf(60));
        LigneCotisation binta = LigneCotisation.builder()
                .id(101L).vehiculeId(VEHICULE).chauffeurId(2L)
                .dateCotisation(LocalDate.of(2026, 6, 16)).nomCotisation("Entretien")
                .montantDu(BigDecimal.valueOf(60)).montantEncaisse(BigDecimal.valueOf(60))
                .statut(StatutLigneCotisation.ENCAISSE).build();
        when(ligneCotisationRepository.findByCriteres(any())).thenAnswer(inv -> {
            LigneCotisationFiltres f = inv.getArgument(0);
            return List.of(aliCotisation, binta).stream()
                    .filter(c -> f.getChauffeurId() == null
                            || f.getChauffeurId().equals(c.getChauffeurId()))
                    .toList();
        });
        when(chauffeurRepository.findById(2L)).thenReturn(Optional.of(
                Chauffeur.builder().id(2L).nom("Diallo").prenom("Binta").build()));
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);
        org.mockito.Mockito.doThrow(new CaisseCreditriceException("Caisse principale",
                        TypeCompteTresorerie.CAISSE, BigDecimal.valueOf(100),
                        BigDecimal.valueOf(120), LocalDate.of(2026, 7, 1)))
                .when(caisseCreditriceGuard)
                .verifier(eq(5L), org.mockito.ArgumentMatchers.argThat(
                        m -> m != null && m.compareTo(BigDecimal.valueOf(120)) == 0),
                        any());

        assertThatThrownBy(() -> useCase.executer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null))
                .isInstanceOf(CaisseCreditriceException.class);

        // Rien n'a été écrit : ni l'arrêté, ni la moindre cotisation restituée.
        verify(arreteCompteRepository, never()).enregistrerEntete(any());
        verify(operationFinanciereRepository, never()).save(any());
        verify(ligneCotisationRepository, never()).marquerRestituee(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("Le compte à débiter se déduit du mode de versement")
    void compte_deduit_du_mode() {
        when(ligneCotisationRepository.findByCriteres(any()))
                .thenReturn(List.of(cotisation(BigDecimal.valueOf(100))));
        when(compteTresorerieResolver.resoudre(null, ModePaiement.MOBILE_MONEY)).thenReturn(8L);

        useCase.executer(PerimetreArrete.CHAUFFEUR, CHAUFFEUR, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.MOBILE_MONEY, null);

        ArgumentCaptor<OperationFinanciere> ops = ArgumentCaptor.forClass(OperationFinanciere.class);
        verify(operationFinanciereRepository).save(ops.capture());
        assertThat(ops.getValue().getCompteTresorerieId()).isEqualTo(8L);
        assertThat(ops.getValue().getModePaiement()).isEqualTo(ModePaiement.MOBILE_MONEY);
        // Le compte est résolu une seule fois, sur le mode : le règlement reprend
        // celui-là, sans repasser par le résolveur.
        verify(compteTresorerieResolver).resoudre(null, ModePaiement.MOBILE_MONEY);
    }

    @Test
    @DisplayName("Sur un véhicule, le fonds paie la contravention collective, pas la dette du collègue")
    void vehicule_chacun_ses_dettes() {
        // Ali a déposé 100 ; Ibrahim doit 30 sans avoir déposé. Ali règle la
        // contravention de l'équipe et repart avec 60 : la dette d'Ibrahim reste.
        Long ibrahim = 2L;
        LigneCreance detteIbrahim = LigneCreance.builder()
                .document(TypeDocumentCreance.RECETTE).documentId(200L)
                .vehiculeId(VEHICULE).chauffeurId(ibrahim)
                .dateReference(LocalDate.of(2026, 6, 10))
                .montantDu(BigDecimal.valueOf(30)).montantRegle(BigDecimal.ZERO)
                .restant(BigDecimal.valueOf(30)).build();

        when(chauffeurRepository.findById(ibrahim)).thenReturn(Optional.of(
                Chauffeur.builder().id(ibrahim).nom("Traoré").prenom("Ibrahim").build()));
        // Le dépôt filtre par chauffeur : sans quoi Ibrahim hériterait du fonds d'Ali.
        when(ligneCotisationRepository.findByCriteres(any())).thenAnswer(invocation -> {
            LigneCotisationFiltres filtres = invocation.getArgument(0);
            return filtres.getChauffeurId() == null || CHAUFFEUR.equals(filtres.getChauffeurId())
                    ? List.of(cotisation(BigDecimal.valueOf(100)))
                    : List.of();
        });
        LigneCreance contravention = LigneCreance.builder()
                .document(TypeDocumentCreance.CONTRAVENTION).documentId(900L).vehiculeId(VEHICULE)
                .dateReference(LocalDate.of(2026, 6, 12))
                .montantDu(BigDecimal.valueOf(40)).montantRegle(BigDecimal.ZERO)
                .restant(BigDecimal.valueOf(40)).build();
        when(contraventionRepository.findById(900L)).thenReturn(Optional.of(
                com.tmk.vtcmanager.application.domain.contravention.Contravention.builder()
                        .id(900L).montant(BigDecimal.valueOf(40)).build()));
        when(creanceRepository.getLignesCreanceParVehicule(VEHICULE))
                .thenReturn(List.of(detteIbrahim, contravention));
        when(creanceRepository.getLignesCreance(ibrahim)).thenReturn(List.of(detteIbrahim));
        when(creanceRepository.getLignesCreance(CHAUFFEUR)).thenReturn(List.of());
        when(compteTresorerieResolver.resoudre(any(), eq(ModePaiement.ESPECES))).thenReturn(5L);

        useCase.executer(PerimetreArrete.VEHICULE, VEHICULE, DEBUT, FIN,
                LocalDate.of(2026, 7, 1), ModePaiement.ESPECES, null);

        ArgumentCaptor<OperationFinanciere> ops = ArgumentCaptor.forClass(OperationFinanciere.class);
        verify(operationFinanciereRepository, org.mockito.Mockito.times(2)).save(ops.capture());

        assertThat(ops.getAllValues()).extracting(o -> o.getCategorie().getCode(), o -> o.getMontant().intValue())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("CONTRAVENTION_REMBOURSEMENT", 40),
                        org.assertj.core.groups.Tuple.tuple("RESTITUTION_COTISATIONS", 60));
        verify(ligneRecetteRepository, org.mockito.Mockito.never()).recalculerDepuisEncaissements(200L);

        // Sa part est consignée : l'arrêté suivant saura ce qu'il a payé.
        ArgumentCaptor<List<com.tmk.vtcmanager.application.domain.arrete.PartCollective>> parts =
                ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerPartsCollectives(parts.capture());
        assertThat(parts.getValue()).singleElement().satisfies(p -> {
            assertThat(p.getArreteId()).isEqualTo(1L);
            assertThat(p.getChauffeurId()).isEqualTo(CHAUFFEUR);
            assertThat(p.getRegle()).isEqualByComparingTo("40");
        });

        ArgumentCaptor<List<ReglementArrete>> reglements = ArgumentCaptor.forClass(List.class);
        verify(arreteCompteRepository).enregistrerReglements(reglements.capture());
        assertThat(reglements.getValue()).singleElement().satisfies(r -> {
            assertThat(r.getChauffeurId()).isEqualTo(CHAUFFEUR);
            assertThat(r.getTotalCotisations()).isEqualByComparingTo("100");
            assertThat(r.getTotalCreancesCompensees()).isEqualByComparingTo("40");
            assertThat(r.getMontantNet()).isEqualByComparingTo("60");
        });
    }
}
