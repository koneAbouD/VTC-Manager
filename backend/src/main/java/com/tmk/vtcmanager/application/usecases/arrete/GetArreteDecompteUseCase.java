package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.recette.LigneRecette;
import com.tmk.vtcmanager.application.domain.recette.LigneRecetteFiltres;
import com.tmk.vtcmanager.application.domain.recette.StatutLigneRecette;
import com.tmk.vtcmanager.application.domain.vehicule.Vehicule;
import com.tmk.vtcmanager.application.ports.document.ArreteDocumentRenderer;
import com.tmk.vtcmanager.application.domain.chauffeur.Chauffeur;
import com.tmk.vtcmanager.application.ports.persistence.ArreteCompteRepository;
import com.tmk.vtcmanager.application.ports.persistence.ChauffeurRepository;
import com.tmk.vtcmanager.application.ports.persistence.ContraventionRepository;
import com.tmk.vtcmanager.application.ports.persistence.LigneRecetteRepository;
import com.tmk.vtcmanager.application.ports.persistence.VehiculeRepository;
import lombok.RequiredArgsConstructor;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Produit le décompte d'un arrêté de compte (enrichi du reste à restituer/dû
 * et des recettes annulées du périmètre sur la période), ou son aperçu avant
 * enregistrement : en PDF, ou en données pour l'écran, qui montre la même chose.
 */
@RequiredArgsConstructor
public class GetArreteDecompteUseCase {

    private final GetArreteUseCase getArreteUseCase;
    private final ArreteDocumentRenderer arreteDocumentRenderer;
    private final LigneRecetteRepository ligneRecetteRepository;
    private final CalculerCompteCourantUseCase calculerCompteCourantUseCase;
    private final VehiculeRepository vehiculeRepository;
    private final ChauffeurRepository chauffeurRepository;
    private final ArreteCompteRepository arreteCompteRepository;
    private final ContraventionRepository contraventionRepository;

    public byte[] executer(Long arreteId) {
        ArreteCompte arrete = getArreteUseCase.detail(arreteId)
                .orElseThrow(() -> new IllegalArgumentException("Arrêté introuvable : " + arreteId));
        return rendre(arrete);
    }

    /** Un arrêté et ce que son décompte montre en plus de lui. */
    public record Decompte(ArreteCompte arrete, List<LigneRecette> recettesAnnulees) {
    }

    /** Ce que montre le PDF de {@link #executer}, pour l'écran. */
    public Optional<Decompte> detail(Long arreteId) {
        return getArreteUseCase.detail(arreteId).map(this::completer);
    }

    /**
     * L'aperçu de l'écran de saisie : toutes les lignes du périmètre, cochables,
     * avec les noms et rappels que porterait le PDF.
     */
    public Decompte apercuEcran(PerimetreArrete perimetre, Long perimetreId, LocalDate debut, LocalDate fin) {
        ArreteCompte arrete = calculerCompteCourantUseCase.construireApercu(perimetre, perimetreId, debut, fin);
        nommer(arrete);
        return completer(arrete);
    }

    /**
     * Décompte de l'arrêté que l'on s'apprête à valider, restreint aux lignes
     * cochées : le document que l'on remet au chauffeur pour qu'il vérifie
     * avant de signer. Rien n'est enregistré.
     *
     * <p>Au moins une cotisation est exigée, comme pour l'arrêté : sans elle la
     * période ne se resserre sur aucun mois, et le relevé jour par jour
     * couvrirait tout l'intervalle demandé — un siècle quand l'écran vise
     * « tout le fonds ».</p>
     */
    public byte[] apercu(PerimetreArrete perimetre, Long perimetreId,
                         LocalDate debut, LocalDate fin, SelectionArrete selection) {
        if (fin.isBefore(debut)) {
            throw new IllegalArgumentException("La fin de période ne peut précéder son début.");
        }
        ArreteCompte arrete = calculerCompteCourantUseCase.simuler(perimetre, perimetreId, debut, fin, selection);
        boolean aucuneCotisation = arrete.getLignes().stream()
                .noneMatch(l -> l.getSens() == SensArrete.CREDIT);
        if (aucuneCotisation) {
            throw new IllegalArgumentException("Sélectionnez au moins une cotisation pour éditer le décompte.");
        }
        nommer(arrete);
        return rendre(arrete);
    }

    /**
     * Ce que la lecture d'un arrêté enregistré obtient par jointure : les
     * immatriculations des lignes et le libellé du périmètre.
     */
    private void nommer(ArreteCompte arrete) {
        Map<Long, String> plaques = new HashMap<>();
        Function<Long, String> plaque = id -> id == null ? null
                : plaques.computeIfAbsent(id, k -> vehiculeRepository.findById(k)
                        .map(Vehicule::getImmatriculation).orElse(null));
        for (LigneArrete l : arrete.getLignes()) {
            l.setImmatriculation(plaque.apply(l.getVehiculeId()));
        }
        for (DetteRestanteArrete d : arrete.getDettesRestantes()) {
            d.setImmatriculation(plaque.apply(d.getVehiculeId()));
        }
        arrete.setPerimetreLibelle(arrete.getPerimetre() == PerimetreArrete.VEHICULE
                ? plaque.apply(arrete.getPerimetreId())
                : arrete.getReglements().stream()
                        .filter(r -> arrete.getPerimetreId().equals(r.getChauffeurId()))
                        .map(ReglementArrete::getChauffeurNom)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null));
    }

    private byte[] rendre(ArreteCompte arrete) {
        Decompte decompte = completer(arrete);
        return arreteDocumentRenderer.renderDecomptePdf(decompte.arrete(), decompte.recettesAnnulees());
    }

    private Decompte completer(ArreteCompte arrete) {
        List<LigneRecette> annulees = recettesAnnulees(arrete);
        abregerNoms(arrete, annulees);
        arrete.setPrecedent(arreteCompteRepository.findPrecedent(arrete.getPerimetre(), arrete.getPerimetreId(),
                arrete.debutMois(), arrete.getId()).orElse(null));
        arrete.setContraventionsSansChauffeur(contraventionsSansChauffeur(arrete));
        return new Decompte(arrete, annulees);
    }

    /**
     * Les contraventions que personne ne porte parce qu'aucun chauffeur n'y est
     * rattaché, là où la condition de travail les veut individuelles. Celles
     * qui ont un chauffeur ont été arrêtées comme dette collective : un
     * changement de réglage depuis ne réécrit pas l'arrêté.
     */
    private Set<Long> contraventionsSansChauffeur(ArreteCompte arrete) {
        Map<Long, Long> vehiculeParContravention = new HashMap<>();
        for (LigneArrete l : arrete.getLignes()) {
            if (l.getDocument() == TypeDocumentCreance.CONTRAVENTION && l.getChauffeurId() == null) {
                vehiculeParContravention.put(l.getDocumentId(), l.getVehiculeId());
            }
        }
        for (DetteRestanteArrete d : arrete.getDettesRestantes()) {
            if (d.getDocument() == TypeDocumentCreance.CONTRAVENTION && d.getChauffeurId() == null) {
                vehiculeParContravention.put(d.getDocumentId(), d.getVehiculeId());
            }
        }
        Map<Long, Boolean> individuelles = new HashMap<>();
        Set<Long> sansChauffeur = new HashSet<>();
        vehiculeParContravention.forEach((id, vehiculeId) -> {
            if (vehiculeId == null || !individuelles.computeIfAbsent(vehiculeId, this::contraventionsIndividuelles)) {
                return;
            }
            contraventionRepository.findById(id)
                    .filter(c -> c.getChauffeur() == null)
                    .ifPresent(c -> sansChauffeur.add(id));
        });
        return sansChauffeur;
    }

    /** Même règle que la vue des créances : collectif suppose le réglage et une équipe. */
    private boolean contraventionsIndividuelles(Long vehiculeId) {
        return vehiculeRepository.findById(vehiculeId)
                .map(v -> v.getConditionTravail() == null
                        || Boolean.FALSE.equals(v.getConditionTravail().getContraventionsCollectives())
                        || v.getConditionTravail().getNbChauffeurs() <= 1)
                .orElse(false);
    }

    /**
     * Les colonnes du document sont étroites : le chauffeur y figure partout
     * par son nom et son premier prénom, plutôt que par un nom complet coupé.
     * Un chauffeur introuvable garde le nom déjà porté par la ligne.
     */
    private void abregerNoms(ArreteCompte arrete, List<LigneRecette> annulees) {
        Map<Long, Optional<String>> noms = new HashMap<>();
        Function<Long, Optional<String>> nom = id -> id == null ? Optional.empty()
                : noms.computeIfAbsent(id, k -> chauffeurRepository.findById(k)
                        .map(Chauffeur::nomEtPremierPrenom)
                        .filter(n -> !n.isEmpty()));
        for (LigneArrete l : arrete.getLignes()) {
            nom.apply(l.getChauffeurId()).ifPresent(l::setChauffeurNom);
        }
        for (DetteRestanteArrete d : arrete.getDettesRestantes()) {
            nom.apply(d.getChauffeurId()).ifPresent(d::setChauffeurNom);
        }
        for (ReglementArrete r : arrete.getReglements()) {
            nom.apply(r.getChauffeurId()).ifPresent(r::setChauffeurNom);
        }
        for (LigneRecette r : annulees) {
            nom.apply(r.getChauffeurId()).ifPresent(r::setChauffeurNom);
        }
    }

    /**
     * Lues au rendu, pas figées dans l'arrêté : une recette annulée n'est pas
     * une créance, elle n'a rien à faire dans le snapshot. La période est celle
     * qu'affiche le décompte, le mois entier.
     */
    private List<LigneRecette> recettesAnnulees(ArreteCompte arrete) {
        boolean parVehicule = arrete.getPerimetre() == PerimetreArrete.VEHICULE;
        return ligneRecetteRepository.findByCriteres(LigneRecetteFiltres.builder()
                        .vehiculeId(parVehicule ? arrete.getPerimetreId() : null)
                        .chauffeurId(parVehicule ? null : arrete.getPerimetreId())
                        .statut(StatutLigneRecette.ANNULEE)
                        .dateDebut(arrete.debutMois())
                        .dateFin(arrete.finMois())
                        .build())
                .stream()
                .sorted(Comparator.comparing(LigneRecette::getDateRecette,
                        Comparator.nullsLast(Comparator.<LocalDate>naturalOrder())))
                .toList();
    }
}
