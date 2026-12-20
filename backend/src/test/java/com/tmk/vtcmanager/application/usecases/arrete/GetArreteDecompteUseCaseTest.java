package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.conditionTravail.ConditionTravail;
import com.tmk.vtcmanager.application.domain.contravention.Contravention;
import com.tmk.vtcmanager.application.domain.recette.LigneRecette;
import com.tmk.vtcmanager.application.domain.recette.LigneRecetteFiltres;
import com.tmk.vtcmanager.application.domain.recette.StatutLigneRecette;
import com.tmk.vtcmanager.application.ports.document.ArreteDocumentRenderer;
import com.tmk.vtcmanager.application.domain.vehicule.Vehicule;
import com.tmk.vtcmanager.application.domain.chauffeur.Chauffeur;
import com.tmk.vtcmanager.application.ports.persistence.ArreteCompteRepository;
import com.tmk.vtcmanager.application.ports.persistence.ChauffeurRepository;
import com.tmk.vtcmanager.application.ports.persistence.ContraventionRepository;
import com.tmk.vtcmanager.application.ports.persistence.LigneRecetteRepository;
import com.tmk.vtcmanager.application.ports.persistence.VehiculeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Décompte PDF : recettes annulées de la période")
class GetArreteDecompteUseCaseTest {

    @Mock private GetArreteUseCase getArreteUseCase;
    @Mock private ArreteDocumentRenderer renderer;
    @Mock private LigneRecetteRepository ligneRecetteRepository;
    @Mock private CalculerCompteCourantUseCase calculerCompteCourantUseCase;
    @Mock private VehiculeRepository vehiculeRepository;
    @Mock private ChauffeurRepository chauffeurRepository;
    @Mock private ArreteCompteRepository arreteCompteRepository;
    @Mock private ContraventionRepository contraventionRepository;
    @InjectMocks private GetArreteDecompteUseCase useCase;

    private static ArreteCompte arrete(PerimetreArrete perimetre) {
        // Bornes resserrées d'un arrêté ancien : la recherche couvre quand même le mois.
        return ArreteCompte.builder().id(1L).perimetre(perimetre).perimetreId(7L)
                .periodeDebut(LocalDate.of(2026, 9, 4)).periodeFin(LocalDate.of(2026, 9, 27)).build();
    }

    @Test
    @DisplayName("arrêté par véhicule : recettes annulées du véhicule, du 1er au dernier jour du mois, triées par date")
    void parVehicule() {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE);
        LigneRecette r20 = LigneRecette.builder().id(2L).dateRecette(LocalDate.of(2026, 9, 20)).build();
        LigneRecette r3 = LigneRecette.builder().id(1L).dateRecette(LocalDate.of(2026, 9, 3)).build();
        when(getArreteUseCase.detail(1L)).thenReturn(Optional.of(a));
        when(ligneRecetteRepository.findByCriteres(any())).thenReturn(List.of(r20, r3));

        useCase.executer(1L);

        ArgumentCaptor<LigneRecetteFiltres> filtres = ArgumentCaptor.forClass(LigneRecetteFiltres.class);
        verify(ligneRecetteRepository).findByCriteres(filtres.capture());
        assertThat(filtres.getValue().getVehiculeId()).isEqualTo(7L);
        assertThat(filtres.getValue().getChauffeurId()).isNull();
        assertThat(filtres.getValue().getStatut()).isEqualTo(StatutLigneRecette.ANNULEE);
        assertThat(filtres.getValue().getDateDebut()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(filtres.getValue().getDateFin()).isEqualTo(LocalDate.of(2026, 9, 30));
        verify(renderer).renderDecomptePdf(eq(a), eq(List.of(r3, r20)));
    }

    @Test
    @DisplayName("arrêté par chauffeur : recettes annulées du chauffeur")
    void parChauffeur() {
        when(getArreteUseCase.detail(1L)).thenReturn(Optional.of(arrete(PerimetreArrete.CHAUFFEUR)));
        when(ligneRecetteRepository.findByCriteres(any())).thenReturn(List.of());

        useCase.executer(1L);

        ArgumentCaptor<LigneRecetteFiltres> filtres = ArgumentCaptor.forClass(LigneRecetteFiltres.class);
        verify(ligneRecetteRepository).findByCriteres(filtres.capture());
        assertThat(filtres.getValue().getChauffeurId()).isEqualTo(7L);
        assertThat(filtres.getValue().getVehiculeId()).isNull();
    }

    @Test
    @DisplayName("tous les tableaux nomment le chauffeur par son nom et son premier prénom")
    void nomsAbreges() {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE);
        a.setLignes(List.of(
                LigneArrete.builder().sens(SensArrete.CREDIT).chauffeurId(3L).chauffeurNom("Jean-Baptiste Marie Kouassi").build(),
                LigneArrete.builder().sens(SensArrete.DEBIT).chauffeurId(3L).chauffeurNom("Jean-Baptiste Marie Kouassi").build(),
                LigneArrete.builder().sens(SensArrete.DEBIT).build()));
        a.setDettesRestantes(List.of(
                DetteRestanteArrete.builder().chauffeurId(3L).build(),
                DetteRestanteArrete.builder().chauffeurId(4L).chauffeurNom("Awa Traoré").build()));
        when(getArreteUseCase.detail(1L)).thenReturn(Optional.of(a));
        when(chauffeurRepository.findById(3L)).thenReturn(Optional.of(
                Chauffeur.builder().nom("Kouassi").prenom("Jean-Baptiste Marie").build()));
        when(chauffeurRepository.findById(4L)).thenReturn(Optional.empty());

        LigneRecette annulee = LigneRecette.builder().chauffeurId(3L).chauffeurNom("Jean-Baptiste Marie Kouassi")
                .dateRecette(LocalDate.of(2026, 9, 3)).build();
        when(ligneRecetteRepository.findByCriteres(any())).thenReturn(List.of(annulee));

        useCase.executer(1L);

        assertThat(annulee.getChauffeurNom()).isEqualTo("Kouassi Jean-Baptiste");

        assertThat(a.getLignes()).extracting(LigneArrete::getChauffeurNom)
                .containsExactly("Kouassi Jean-Baptiste", "Kouassi Jean-Baptiste", null);
        assertThat(a.getDettesRestantes()).extracting(DetteRestanteArrete::getChauffeurNom)
                .containsExactly("Kouassi Jean-Baptiste", "Awa Traoré");
    }

    @Test
    @DisplayName("l'arrêté précédent du périmètre est cherché avant le premier jour du mois")
    void arretePrecedent() {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE);
        ArreteCompte aout = ArreteCompte.builder().id(9L).build();
        when(getArreteUseCase.detail(1L)).thenReturn(Optional.of(a));
        when(arreteCompteRepository.findPrecedent(PerimetreArrete.VEHICULE, 7L, LocalDate.of(2026, 9, 1), 1L))
                .thenReturn(Optional.of(aout));

        useCase.executer(1L);

        assertThat(a.getPrecedent()).isSameAs(aout);
    }

    private void arreteAvecContraventions(ArreteCompte a, boolean collectives) {
        a.setLignes(List.of(LigneArrete.builder().document(TypeDocumentCreance.CONTRAVENTION).documentId(20L)
                .vehiculeId(7L).sens(SensArrete.DEBIT).build()));
        a.setDettesRestantes(List.of(DetteRestanteArrete.builder().document(TypeDocumentCreance.CONTRAVENTION)
                .documentId(21L).vehiculeId(7L).build()));
        when(getArreteUseCase.detail(1L)).thenReturn(Optional.of(a));
        ConditionTravail condition = new ConditionTravail();
        condition.setNbChauffeurs(2);
        condition.setContraventionsCollectives(collectives);
        when(vehiculeRepository.findById(7L))
                .thenReturn(Optional.of(Vehicule.builder().conditionTravail(condition).build()));
    }

    @Test
    @DisplayName("mode individuel : seules les contraventions sans chauffeur quittent les dettes collectives")
    void contraventionsSansChauffeur() {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE);
        arreteAvecContraventions(a, false);
        when(contraventionRepository.findById(20L)).thenReturn(Optional.of(Contravention.builder().build()));
        // Rattachée : arrêtée comme collective avant le changement de réglage.
        when(contraventionRepository.findById(21L)).thenReturn(Optional.of(
                Contravention.builder().chauffeur(Chauffeur.builder().id(3L).build()).build()));

        useCase.executer(1L);

        assertThat(a.getContraventionsSansChauffeur()).containsExactly(20L);
    }

    @Test
    @DisplayName("mode collectif : aucune contravention ne quitte les dettes collectives")
    void contraventionsCollectives() {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE);
        arreteAvecContraventions(a, true);

        useCase.executer(1L);

        assertThat(a.getContraventionsSansChauffeur()).isEmpty();
    }

    private static final LocalDate DEBUT = LocalDate.of(2000, 1, 1);
    private static final LocalDate FIN = LocalDate.of(2100, 12, 31);

    @Test
    @DisplayName("aperçu : décompte simulé sur la sélection, nommé comme un arrêté enregistré")
    void apercuSurSelection() {
        SelectionArrete selection = new SelectionArrete(Set.of(10L), Set.of());
        ArreteCompte simule = ArreteCompte.builder()
                .perimetre(PerimetreArrete.VEHICULE).perimetreId(7L)
                .periodeDebut(LocalDate.of(2026, 9, 1)).periodeFin(LocalDate.of(2026, 9, 30))
                .lignes(List.of(LigneArrete.builder().document(TypeDocumentCreance.COTISATION)
                        .documentId(10L).vehiculeId(7L).sens(SensArrete.CREDIT).build()))
                .reglements(List.of(ReglementArrete.builder().chauffeurId(3L).chauffeurNom("Kouassi").build()))
                .dettesRestantes(List.of(DetteRestanteArrete.builder().vehiculeId(7L).build()))
                .build();
        when(calculerCompteCourantUseCase.simuler(PerimetreArrete.VEHICULE, 7L, DEBUT, FIN, selection))
                .thenReturn(simule);
        when(vehiculeRepository.findById(7L))
                .thenReturn(Optional.of(Vehicule.builder().immatriculation("1234-AB-01").build()));
        when(ligneRecetteRepository.findByCriteres(any())).thenReturn(List.of());

        useCase.apercu(PerimetreArrete.VEHICULE, 7L, DEBUT, FIN, selection);

        assertThat(simule.getPerimetreLibelle()).isEqualTo("1234-AB-01");
        assertThat(simule.getLignes().get(0).getImmatriculation()).isEqualTo("1234-AB-01");
        assertThat(simule.getDettesRestantes().get(0).getImmatriculation()).isEqualTo("1234-AB-01");
        verify(renderer).renderDecomptePdf(eq(simule), eq(List.of()));
    }

    @Test
    @DisplayName("écran de saisie : l'aperçu porte les mêmes noms et recettes annulées que le PDF, sans PDF")
    void apercuEcran() {
        ArreteCompte apercu = arrete(PerimetreArrete.VEHICULE);
        apercu.setLignes(List.of(LigneArrete.builder().document(TypeDocumentCreance.COTISATION)
                .chauffeurId(3L).vehiculeId(7L).sens(SensArrete.CREDIT).build()));
        when(calculerCompteCourantUseCase.construireApercu(PerimetreArrete.VEHICULE, 7L, DEBUT, FIN))
                .thenReturn(apercu);
        when(vehiculeRepository.findById(7L))
                .thenReturn(Optional.of(Vehicule.builder().immatriculation("1234-AB-01").build()));
        when(chauffeurRepository.findById(3L)).thenReturn(Optional.of(
                Chauffeur.builder().nom("Kouassi").prenom("Jean-Baptiste Marie").build()));
        LigneRecette annulee = LigneRecette.builder().dateRecette(LocalDate.of(2026, 9, 3)).build();
        when(ligneRecetteRepository.findByCriteres(any())).thenReturn(List.of(annulee));

        GetArreteDecompteUseCase.Decompte decompte =
                useCase.apercuEcran(PerimetreArrete.VEHICULE, 7L, DEBUT, FIN);

        assertThat(decompte.recettesAnnulees()).containsExactly(annulee);
        assertThat(decompte.arrete().getPerimetreLibelle()).isEqualTo("1234-AB-01");
        assertThat(decompte.arrete().getLignes().get(0).getChauffeurNom()).isEqualTo("Kouassi Jean-Baptiste");
        verify(renderer, never()).renderDecomptePdf(any(), any());
    }

    @Test
    @DisplayName("aperçu sans cotisation cochée : refusé, aucun PDF")
    void apercuSansCotisation() {
        SelectionArrete selection = new SelectionArrete(Set.of(), null);
        when(calculerCompteCourantUseCase.simuler(PerimetreArrete.CHAUFFEUR, 3L, DEBUT, FIN, selection))
                .thenReturn(ArreteCompte.builder().perimetre(PerimetreArrete.CHAUFFEUR).perimetreId(3L).build());

        assertThatThrownBy(() -> useCase.apercu(PerimetreArrete.CHAUFFEUR, 3L, DEBUT, FIN, selection))
                .isInstanceOf(IllegalArgumentException.class);
        verify(renderer, never()).renderDecomptePdf(any(), any());
    }
}
