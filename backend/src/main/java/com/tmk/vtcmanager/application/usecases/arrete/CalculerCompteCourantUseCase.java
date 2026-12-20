package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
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
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Calcule (sans rien écrire) le décompte d'un arrêté de compte : par bénéficiaire
 * chauffeur, le fonds de cotisation de la période face aux créances ouvertes,
 * l'allocation de compensation par antériorité, le net et le reliquat.
 *
 * <p>Fonds = Σ de la part <b>encore détenue</b> des cotisations actives
 * (montant_encaisse − montant_restitue) : une ligne déjà rendue en partie par un
 * arrêté précédent n'y revient pas. Les cotisations impayées ne sont pas dans le
 * fonds et ne sont pas comptées comme créance ici — mathématiquement équivalent
 * à « cotisations dues − créances incl. cotisations impayées » —, mais elles
 * restent dues dans la balance âgée tant qu'elles ne sont pas soldées.</p>
 *
 * <p><b>Ordre de règlement.</b> D'abord les dettes antérieures — datées d'avant
 * le premier mois de cotisations arrêté —, puis les dettes collectives, enfin
 * les dettes individuelles. Dans chaque temps, la plus ancienne d'abord.</p>
 *
 * <p><b>Mutualisation par véhicule.</b> Chaque chauffeur éteint d'abord ses
 * propres créances. Sur un arrêté <b>par véhicule</b>, le fonds qui lui reste
 * ensuite éteint les créances que les autres chauffeurs du véhicule n'ont pas
 * pu couvrir : le véhicule est alors une caisse commune, et l'argent déposé par
 * l'un peut solder la dette de l'autre — celui qui a financé voit d'autant
 * baisser le net qui lui est versé. Sur un arrêté <b>par chauffeur</b>, il n'y a
 * qu'un bénéficiaire : rien ne se croise.</p>
 *
 * <p><b>Dettes collectives.</b> Une contravention que la condition de travail
 * met en dette collective — ou qui n'a pas de chauffeur rattaché — est due par
 * le véhicule, pas par un chauffeur. Elle n'entre que dans un arrêté par
 * véhicule, et se partage à parts égales entre les dépôts encore disponibles à
 * son tour de règlement : ce qu'un dépôt ne peut pas
 * couvrir de sa part passe aux autres. Sa ligne d'arrêté ne porte aucun
 * chauffeur, et ce qu'il en reste n'est le reliquat de personne. Un arrêté par
 * chauffeur ne la règle pas, mais la rappelle parmi les dettes restantes.</p>
 */
@RequiredArgsConstructor
public class CalculerCompteCourantUseCase {

    private static final Set<StatutLigneCotisation> STATUTS_FONDS = Set.of(
            StatutLigneCotisation.EN_ATTENTE,
            StatutLigneCotisation.PARTIELLEMENT_ENCAISSE,
            StatutLigneCotisation.ENCAISSE);

    /**
     * L'ordre dans lequel un fonds éteint les créances : la plus ancienne
     * d'abord. L'identifiant départage deux documents du même jour, pour que le
     * décompte affiché et le décompte enregistré parlent des mêmes lignes.
     */
    private static final Comparator<CreanceOuverte> PAR_ANTERIORITE =
            Comparator.<CreanceOuverte, LocalDate>comparing(c -> c.ligne.getDateReference(),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(c -> c.ligne.getDocumentId());

    private final LigneCotisationRepository ligneCotisationRepository;
    private final CreanceRepository creanceRepository;
    private final ChauffeurRepository chauffeurRepository;

    /** Décomptes par bénéficiaire (arrêté total : toutes les lignes). */
    public List<DecompteBeneficiaire> calculer(PerimetreArrete perimetre, Long perimetreId,
                                               LocalDate debut, LocalDate fin) {
        return calculer(perimetre, perimetreId, debut, fin, SelectionArrete.tout());
    }

    /**
     * Décomptes par bénéficiaire (seuls ceux avec matière à arrêter), restreints à
     * la sélection : seules les cotisations retenues forment le fonds et seules les
     * créances retenues sont compensables (arrêté partiel).
     *
     * <p><b>La période ne borne que le fonds.</b> Les créances ouvertes sont prises
     * toutes périodes confondues : un dépôt doit pouvoir éteindre une dette plus
     * ancienne que lui, et la compensation se fait par antériorité. C'est aux
     * écrans de dire lesquelles sortent de la période demandée.</p>
     */
    public List<DecompteBeneficiaire> calculer(PerimetreArrete perimetre, Long perimetreId,
                                               LocalDate debut, LocalDate fin,
                                               SelectionArrete selection) {
        Long vehiculeId = perimetre == PerimetreArrete.VEHICULE ? perimetreId : null;

        List<Brouillon> brouillons = new ArrayList<>();
        for (Long chauffeurId : resoudreBeneficiaires(perimetre, perimetreId, debut, fin)) {
            List<LigneCotisation> cotisations = cotisationsFonds(chauffeurId, vehiculeId, debut, fin).stream()
                    .filter(selection::cotisationIncluse)
                    .toList();
            // Toutes les créances ouvertes, y compris celles que la sélection
            // écarte : le reliquat se mesure sur ce que le chauffeur doit
            // vraiment. N'en garder que les cochées ferait déclarer à l'arrêté —
            // et à son PDF — une dette résiduelle inférieure à la réalité, alors
            // qu'il suffit d'en décocher une pour qu'elle cesse d'exister sur le
            // papier.
            List<CreanceOuverte> creances = creancesOuvertes(chauffeurId, vehiculeId).stream()
                    .map(c -> new CreanceOuverte(c, selection.creanceIncluse(c)))
                    .toList();
            brouillons.add(new Brouillon(chauffeurId, cotisations, creances));
        }

        LocalDate debutArrete = debutDuFonds(brouillons, debut);
        List<CreanceOuverte> collectives = perimetre != PerimetreArrete.VEHICULE ? List.of()
                : dettesDuVehicule(perimetreId).stream()
                        .map(c -> new CreanceOuverte(c, selection.creanceIncluse(c)))
                        .filter(c -> c.retenue)
                        .sorted(PAR_ANTERIORITE)
                        .toList();

        // 1. Les dettes antérieures : chacun les siennes, puis celles de l'équipe.
        brouillons.forEach(b -> imputer(b, b.creances.stream().filter(c -> avant(c, debutArrete)).toList()));
        collectives.stream().filter(c -> avant(c, debutArrete)).forEach(c -> partager(brouillons, c));
        // 2. Les autres dettes collectives, que l'équipe doit à parts égales.
        collectives.stream().filter(c -> !avant(c, debutArrete)).forEach(c -> partager(brouillons, c));
        // 3. Les dettes individuelles : chacun les siennes (les antérieures
        //    encore ouvertes ont déjà épuisé le fonds de leur débiteur).
        brouillons.forEach(b -> imputer(b, b.creances));

        if (perimetre == PerimetreArrete.VEHICULE) {
            // 4. Ce qui reste disponible passe aux créances encore ouvertes des
            //    autres chauffeurs du véhicule, dans l'ordre d'antériorité — la
            //    plus vieille dette d'abord, peu importe qui la porte.
            List<CreanceOuverte> dettesChauffeurs = brouillons.stream()
                    .flatMap(b -> b.creances.stream())
                    .sorted(PAR_ANTERIORITE)
                    .toList();
            brouillons.forEach(b -> imputer(b, dettesChauffeurs));
        }

        return brouillons.stream()
                .map(b -> figer(b, debut, fin))
                .filter(DecompteBeneficiaire::estNonVide)
                .toList();
    }

    /**
     * Aperçu non persisté : un ArreteCompte transient prêt à afficher.
     *
     * <p>Toutes les créances ouvertes y figurent, pas seulement celles que le
     * fonds atteint : chaque ligne porte ce qu'elle éteint ({@code montant}) et
     * ce qu'elle doit ({@code restant}). Ne montrer que les créances couvertes
     * laissait l'utilisateur valider sans voir le reste dû, et lui interdisait
     * d'arbitrer entre une vieille créance et une récente.
     */
    public ArreteCompte construireApercu(PerimetreArrete perimetre, Long perimetreId,
                                         LocalDate debut, LocalDate fin) {
        List<DecompteBeneficiaire> decomptes = calculer(perimetre, perimetreId, debut, fin);
        // Ce qu'une créance reçoit, tous financeurs confondus : sur un arrêté par
        // véhicule elle peut être couverte par le fonds de plusieurs chauffeurs,
        // et n'afficher que la part de son propriétaire la ferait passer pour
        // moins couverte qu'elle ne l'est.
        Map<SelectionArrete.CreanceKey, BigDecimal> impute = new LinkedHashMap<>();
        for (DecompteBeneficiaire.Allocation a : compensationsCumulees(decomptes)) {
            impute.put(cle(a.getCreance()), a.getMontant());
        }

        List<LigneArrete> lignes = new ArrayList<>();
        List<ReglementArrete> reglements = new ArrayList<>();
        for (DecompteBeneficiaire d : decomptes) {
            for (LigneCotisation cot : d.getCotisations()) {
                lignes.add(LigneArrete.builder()
                        .document(TypeDocumentCreance.COTISATION)
                        .documentId(cot.getId())
                        .chauffeurId(cot.getChauffeurId())
                        .vehiculeId(cot.getVehiculeId())
                        .dateDocument(cot.getDateCotisation())
                        .montant(cot.fondRestituable())
                        .sens(SensArrete.CREDIT)
                        .build());
            }
            for (LigneCreance c : d.getCreances()) {
                lignes.add(LigneArrete.builder()
                        .document(c.getDocument())
                        .documentId(c.getDocumentId())
                        .chauffeurId(d.getChauffeurId())
                        .vehiculeId(c.getVehiculeId())
                        .dateDocument(c.getDateReference())
                        .montant(impute.getOrDefault(cle(c), BigDecimal.ZERO))
                        .restant(c.getRestant())
                        .montantDu(c.getMontantDu())
                        .resteApres(c.getRestant().subtract(impute.getOrDefault(cle(c), BigDecimal.ZERO)))
                        .sens(SensArrete.DEBIT)
                        .build());
            }
            reglements.add(ReglementArrete.builder()
                    .chauffeurId(d.getChauffeurId())
                    .chauffeurNom(d.getChauffeurNom())
                    .totalCotisations(d.getFond())
                    .totalCreancesCompensees(d.getTotalCompense())
                    .partDettesCollectives(d.partDettesCollectives())
                    .montantNet(d.getNet())
                    .reliquatReporte(d.getReliquat())
                    .reliquatAnterieur(d.getReliquatAnterieur())
                    .build());
        }
        // Les dettes collectives, sans débiteur : l'écran les présente à part
        // et laisse l'utilisateur décider s'il les fait payer au fonds commun.
        if (perimetre == PerimetreArrete.VEHICULE) {
            for (LigneCreance c : dettesDuVehicule(perimetreId)) {
                lignes.add(LigneArrete.builder()
                        .document(c.getDocument())
                        .documentId(c.getDocumentId())
                        .vehiculeId(c.getVehiculeId())
                        .dateDocument(c.getDateReference())
                        .montant(impute.getOrDefault(cle(c), BigDecimal.ZERO))
                        .restant(c.getRestant())
                        .montantDu(c.getMontantDu())
                        .resteApres(c.getRestant().subtract(impute.getOrDefault(cle(c), BigDecimal.ZERO)))
                        .sens(SensArrete.DEBIT)
                        .build());
            }
        }

        return ArreteCompte.builder()
                .perimetre(perimetre)
                .perimetreId(perimetreId)
                .periodeDebut(debut)
                .periodeFin(fin)
                .lignes(lignes)
                .reglements(reglements)
                .dettesRestantes(dettesRestantes(decomptes, perimetre, perimetreId, fin))
                .build();
    }

    /**
     * L'arrêté tel qu'il serait enregistré pour cette sélection, sans rien
     * écrire : mêmes lignes, mêmes règlements, même reste dû que
     * {@link ArreterCompteUseCase}. C'est la matière du PDF d'aperçu — à la
     * différence de {@link #construireApercu}, qui montre toutes les lignes pour
     * qu'on choisisse, celui-ci ne garde que ce que la sélection arrête.
     *
     * <p>Ni identifiant ni référence : le document doit se lire comme un
     * projet. Les noms et immatriculations sont laissés à l'appelant.</p>
     */
    public ArreteCompte simuler(PerimetreArrete perimetre, Long perimetreId,
                                LocalDate debut, LocalDate fin, SelectionArrete selection) {
        List<DecompteBeneficiaire> tousDecomptes = calculer(perimetre, perimetreId, debut, fin, selection);
        List<DecompteBeneficiaire> decomptes = tousDecomptes.stream()
                .filter(DecompteBeneficiaire::aMatiereAArreter)
                .toList();

        List<LigneArrete> lignes = new ArrayList<>();
        for (DecompteBeneficiaire d : decomptes) {
            for (LigneCotisation cot : d.getCotisations()) {
                lignes.add(LigneArrete.builder()
                        .document(TypeDocumentCreance.COTISATION)
                        .documentId(cot.getId())
                        .chauffeurId(cot.getChauffeurId())
                        .chauffeurNom(d.getChauffeurNom())
                        .vehiculeId(cot.getVehiculeId())
                        .dateDocument(cot.getDateCotisation())
                        .montant(cot.fondRestituable())
                        .sens(SensArrete.CREDIT)
                        .build());
            }
        }
        for (DecompteBeneficiaire.Allocation alloc : compensationsCumulees(decomptes)) {
            LigneCreance creance = alloc.getCreance();
            lignes.add(LigneArrete.builder()
                    .document(creance.getDocument())
                    .documentId(creance.getDocumentId())
                    .chauffeurId(creance.getChauffeurId())
                    .chauffeurNom(creance.getChauffeurNom())
                    .vehiculeId(creance.getVehiculeId())
                    .dateDocument(creance.getDateReference())
                    .montant(alloc.getMontant())
                    .montantDu(creance.getMontantDu())
                    .resteApres(creance.getRestant().subtract(alloc.getMontant()).max(BigDecimal.ZERO))
                    .sens(SensArrete.DEBIT)
                    .build());
        }

        List<ReglementArrete> reglements = decomptes.stream()
                .map(d -> ReglementArrete.builder()
                        .chauffeurId(d.getChauffeurId())
                        .chauffeurNom(d.getChauffeurNom())
                        .totalCotisations(d.getFond())
                        .totalCreancesCompensees(d.getTotalCompense())
                        .partDettesCollectives(d.partDettesCollectives())
                        .montantNet(d.getNet())
                        .reliquatReporte(d.getReliquat())
                        .reliquatAnterieur(d.getReliquatAnterieur())
                        .build())
                .toList();

        return ArreteCompte.builder()
                .perimetre(perimetre)
                .perimetreId(perimetreId)
                .periodeDebut(debutEffectif(decomptes, debut))
                .periodeFin(finEffective(decomptes, fin))
                .dateArrete(LocalDate.now())
                .lignes(lignes)
                .reglements(reglements)
                .dettesRestantes(dettesRestantes(tousDecomptes, perimetre, perimetreId, fin))
                .build();
    }

    /**
     * Période réellement couverte : les mois des cotisations restituées, du
     * premier au dernier jour.
     *
     * <p>Un arrêté se lit au mois — « septembre », pas « du 4 au 27 » parce
     * que la première cotisation tombe un 4. L'utilisateur qui vide tout un
     * compte courant demande « depuis toujours » : on borne donc aux mois
     * réellement arrêtés, en gardant les mois demandés quand rien ne permet
     * de resserrer (arrêté de pures dettes).
     */
    static LocalDate debutEffectif(List<DecompteBeneficiaire> decomptes, LocalDate demande) {
        return datesCotisations(decomptes).min(LocalDate::compareTo).orElse(demande).withDayOfMonth(1);
    }

    static LocalDate finEffective(List<DecompteBeneficiaire> decomptes, LocalDate demandee) {
        LocalDate fin = datesCotisations(decomptes).max(LocalDate::compareTo).orElse(demandee);
        return fin.withDayOfMonth(fin.lengthOfMonth());
    }

    private static Stream<LocalDate> datesCotisations(List<DecompteBeneficiaire> decomptes) {
        return decomptes.stream()
                .flatMap(d -> d.getCotisations().stream())
                .map(LigneCotisation::getDateCotisation)
                .filter(Objects::nonNull);
    }

    /**
     * Les créances que l'arrêté éteint, une entrée par document, avec le total
     * imputé dessus.
     *
     * <p>Sur un arrêté par véhicule, le fonds de plusieurs chauffeurs peut
     * couvrir la même créance. Elle ne doit pourtant donner qu'une écriture de
     * compensation et qu'une ligne d'arrêté : deux encaissements pour un même
     * document se liraient comme deux versements du chauffeur, et l'annulation
     * aurait deux fois la même créance à rouvrir.</p>
     */
    public static List<DecompteBeneficiaire.Allocation> compensationsCumulees(
            List<DecompteBeneficiaire> decomptes) {
        Map<SelectionArrete.CreanceKey, DecompteBeneficiaire.Allocation> parDocument =
                new LinkedHashMap<>();
        for (DecompteBeneficiaire d : decomptes) {
            for (DecompteBeneficiaire.Allocation a : d.getAllocations()) {
                parDocument.merge(cle(a.getCreance()), a,
                        (deja, ajout) -> new DecompteBeneficiaire.Allocation(deja.getCreance(),
                                deja.getMontant().add(ajout.getMontant())));
            }
        }
        return List.copyOf(parDocument.values());
    }

    /**
     * Les créances datées jusqu'à la fin de période que l'arrêté laisse
     * ouvertes, avec ce qu'elles doivent encore : le détail du reste dû.
     *
     * <p>Toutes les créances des bénéficiaires, décochées comprises, et sur un
     * arrêté par véhicule les dettes collectives du véhicule. Sur un arrêté par
     * chauffeur, celles des véhicules où il cotise y figurent aussi, sans
     * débiteur : il ne les règle pas, mais rendre un dépôt sans les voir ferait
     * oublier qu'il en doit sa part. Les postérieures à la
     * période en sont exclues, comme du reliquat : elles relèvent de l'arrêté
     * suivant.</p>
     */
    public List<DetteRestanteArrete> dettesRestantes(List<DecompteBeneficiaire> decomptes,
                                                     PerimetreArrete perimetre, Long perimetreId,
                                                     LocalDate fin) {
        Map<SelectionArrete.CreanceKey, BigDecimal> impute = new LinkedHashMap<>();
        for (DecompteBeneficiaire.Allocation a : compensationsCumulees(decomptes)) {
            impute.put(cle(a.getCreance()), a.getMontant());
        }
        Map<SelectionArrete.CreanceKey, LigneCreance> creances = new LinkedHashMap<>();
        decomptes.forEach(d -> d.getCreancesOuvertes().forEach(c -> creances.putIfAbsent(cle(c), c)));
        if (perimetre == PerimetreArrete.VEHICULE) {
            dettesDuVehicule(perimetreId).forEach(c -> creances.putIfAbsent(cle(c), c));
        } else {
            decomptes.stream()
                    .flatMap(d -> d.getCotisations().stream())
                    .map(LigneCotisation::getVehiculeId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .flatMap(id -> dettesDuVehicule(id).stream())
                    .forEach(c -> creances.putIfAbsent(cle(c), c));
        }
        return creances.values().stream()
                .filter(c -> c.getDateReference() == null || fin == null || !c.getDateReference().isAfter(fin))
                .map(c -> DetteRestanteArrete.builder()
                        .document(c.getDocument())
                        .documentId(c.getDocumentId())
                        .chauffeurId(c.getChauffeurId())
                        .vehiculeId(c.getVehiculeId())
                        .chauffeurNom(c.getChauffeurNom())
                        .dateDocument(c.getDateReference())
                        .montantDu(c.getMontantDu())
                        .reste(c.getRestant().subtract(impute.getOrDefault(cle(c), BigDecimal.ZERO)))
                        .build())
                .filter(d -> d.getReste().signum() > 0)
                .sorted(Comparator.comparing(DetteRestanteArrete::getDateDocument,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(DetteRestanteArrete::getDocumentId))
                .toList();
    }

    // ── Interne ──────────────────────────────────────────────────────────────

    /**
     * Impute le fonds encore disponible d'un chauffeur sur des créances, de la
     * plus ancienne à la plus récente. Rejouable : une créance déjà éteinte ou
     * décochée est passée, et un fonds épuisé arrête la boucle — c'est ce qui
     * permet de rappeler la méthode pour la mutualisation sans rien compter deux
     * fois.
     */
    private void imputer(Brouillon b, List<CreanceOuverte> creances) {
        for (CreanceOuverte c : creances) {
            if (b.disponible.signum() <= 0) return;
            if (!c.retenue || c.reste.signum() <= 0) continue;
            BigDecimal part = b.disponible.min(c.reste);
            b.allocations.add(new DecompteBeneficiaire.Allocation(c.ligne, part));
            b.disponible = b.disponible.subtract(part);
            c.reste = c.reste.subtract(part);
        }
    }

    /**
     * Partage une dette collective à parts égales entre les fonds encore
     * disponibles. Servis du plus petit au plus grand : celui qui ne peut pas
     * couvrir sa part donne ce qu'il a, et le manque se répartit sur les
     * suivants. Parts arrondies au franc, le dernier prenant le reste.
     */
    private void partager(List<Brouillon> brouillons, CreanceOuverte dette) {
        List<Brouillon> contributeurs = brouillons.stream()
                .filter(b -> b.disponible.signum() > 0)
                .sorted(Comparator.<Brouillon, BigDecimal>comparing(b -> b.disponible)
                        .thenComparing(b -> b.chauffeurId))
                .toList();
        for (int i = 0; i < contributeurs.size(); i++) {
            Brouillon b = contributeurs.get(i);
            int restants = contributeurs.size() - i;
            BigDecimal part = restants == 1 ? dette.reste
                    : dette.reste.divide(BigDecimal.valueOf(restants), 0, RoundingMode.DOWN);
            part = part.min(b.disponible);
            if (part.signum() <= 0) continue;
            b.allocations.add(new DecompteBeneficiaire.Allocation(dette.ligne, part));
            b.disponible = b.disponible.subtract(part);
            dette.reste = dette.reste.subtract(part);
        }
    }

    /**
     * Premier jour du premier mois de cotisations : ce que l'arrêté enregistré
     * portera comme début (voir {@link #debutEffectif}). La période demandée ne
     * convient pas — « tout le fonds » remonte à un siècle, et aucune dette n'y
     * serait antérieure.
     */
    private static LocalDate debutDuFonds(List<Brouillon> brouillons, LocalDate demande) {
        return brouillons.stream()
                .flatMap(b -> b.cotisations.stream())
                .map(LigneCotisation::getDateCotisation)
                .filter(Objects::nonNull)
                .min(LocalDate::compareTo).orElse(demande).withDayOfMonth(1);
    }

    /** Fige un brouillon en décompte : les totaux se lisent sur l'état final des créances. */
    private DecompteBeneficiaire figer(Brouillon b, LocalDate debut, LocalDate fin) {
        BigDecimal totalCompense = b.allocations.stream()
                .map(DecompteBeneficiaire.Allocation::getMontant)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Ce qui reste dû SUR SES créances, quel que soit le fonds qui les a
        // entamées : sur un arrêté par véhicule, une dette éteinte par le
        // chauffeur d'à côté n'est plus un reliquat pour son porteur.
        //
        // Borné à la fin de période : le reliquat est ce que CETTE période
        // laisse à la suivante. Une créance postérieure reste compensable, mais
        // si le fonds ne l'atteint pas elle sera simplement une créance de la
        // période suivante, pas un report.
        BigDecimal reliquat = b.creances.stream()
                .filter(c -> !apres(c, fin))
                .map(c -> c.reste)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Ce que les périodes précédentes lui ont laissé, tel qu'il le devait
        // en entrant dans cet arrêté.
        BigDecimal reliquatAnterieur = b.creances.stream()
                .filter(c -> avant(c, debut))
                .map(c -> c.ligne.getRestant())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Ce que l'arrêté éteint sur SES créances, quel que soit le fonds qui
        // paie : c'est ce qui garde à l'écran le chauffeur sans dépôt dont un
        // collègue solde la dette.
        BigDecimal compenseSurSesCreances = b.creances.stream()
                .map(c -> c.ligne.getRestant().subtract(c.reste))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<LigneCreance> retenues = b.creances.stream()
                .filter(c -> c.retenue)
                .map(c -> c.ligne)
                .toList();
        return new DecompteBeneficiaire(b.chauffeurId,
                nomChauffeur(b.chauffeurId, b.cotisations, retenues),
                b.cotisations, b.fond, retenues,
                b.creances.stream().map(c -> c.ligne).toList(), b.allocations,
                totalCompense, b.fond.subtract(totalCompense), reliquat, reliquatAnterieur,
                compenseSurSesCreances);
    }

    /** Créance datée avant le début de période. Une date inconnue n'est ni avant ni après. */
    private static boolean avant(CreanceOuverte c, LocalDate debut) {
        LocalDate d = c.ligne.getDateReference();
        return d != null && debut != null && d.isBefore(debut);
    }

    private static boolean apres(CreanceOuverte c, LocalDate fin) {
        LocalDate d = c.ligne.getDateReference();
        return d != null && fin != null && d.isAfter(fin);
    }

    private static SelectionArrete.CreanceKey cle(LigneCreance creance) {
        return new SelectionArrete.CreanceKey(creance.getDocument(), creance.getDocumentId());
    }

    private Set<Long> resoudreBeneficiaires(PerimetreArrete perimetre, Long perimetreId,
                                            LocalDate debut, LocalDate fin) {
        if (perimetre == PerimetreArrete.CHAUFFEUR) {
            return new LinkedHashSet<>(List.of(perimetreId));
        }
        // VEHICULE : tous les chauffeurs ayant un fonds sur la période OU une créance ouverte sur ce véhicule.
        Set<Long> beneficiaires = new LinkedHashSet<>();
        cotisationsFonds(null, perimetreId, debut, fin)
                .forEach(l -> beneficiaires.add(l.getChauffeurId()));
        creanceRepository.getLignesCreanceParVehicule(perimetreId).stream()
                .filter(c -> c.getDocument() != TypeDocumentCreance.COTISATION)
                .filter(c -> c.getChauffeurId() != null)
                .forEach(c -> beneficiaires.add(c.getChauffeurId()));
        return beneficiaires;
    }

    private List<LigneCotisation> cotisationsFonds(Long chauffeurId, Long vehiculeId,
                                                   LocalDate debut, LocalDate fin) {
        LigneCotisationFiltres filtres = LigneCotisationFiltres.builder()
                .chauffeurId(chauffeurId)
                .vehiculeId(vehiculeId)
                .dateDebut(debut)
                .dateFin(fin)
                .build();
        return ligneCotisationRepository.findByCriteres(filtres).stream()
                .filter(l -> STATUTS_FONDS.contains(l.getStatut()))
                .filter(l -> l.fondRestituable().signum() > 0)
                .toList();
    }

    private List<LigneCreance> creancesOuvertes(Long chauffeurId, Long vehiculeId) {
        return creanceRepository.getLignesCreance(chauffeurId).stream()
                .filter(c -> c.getDocument() != TypeDocumentCreance.COTISATION)
                .filter(c -> vehiculeId == null || vehiculeId.equals(c.getVehiculeId()))
                .filter(c -> c.getRestant() != null && c.getRestant().signum() > 0)
                .toList();
    }

    /** Dettes collectives du véhicule : ses créances ouvertes que personne ne porte seul. */
    private List<LigneCreance> dettesDuVehicule(Long vehiculeId) {
        return creanceRepository.getLignesCreanceParVehicule(vehiculeId).stream()
                .filter(c -> c.getChauffeurId() == null)
                .filter(c -> c.getDocument() != TypeDocumentCreance.COTISATION)
                .filter(c -> c.getRestant() != null && c.getRestant().signum() > 0)
                .toList();
    }

    private String nomChauffeur(Long chauffeurId, List<LigneCotisation> cotisations, List<LigneCreance> creances) {
        Optional<Chauffeur> ch = chauffeurRepository.findById(chauffeurId);
        if (ch.isPresent()) {
            String prenom = ch.get().getPrenom() != null ? ch.get().getPrenom() : "";
            String nom = ch.get().getNom() != null ? ch.get().getNom() : "";
            String complet = (prenom + " " + nom).trim();
            if (!complet.isEmpty()) return complet;
        }
        return cotisations.stream().map(LigneCotisation::getChauffeurNom).filter(n -> n != null && !n.isBlank())
                .findFirst()
                .or(() -> creances.stream().map(LigneCreance::getChauffeurNom).filter(n -> n != null && !n.isBlank()).findFirst())
                .orElse("Chauffeur #" + chauffeurId);
    }

    /** Créance en cours d'imputation : ce qu'il en reste à mesure que les fonds l'éteignent. */
    private static final class CreanceOuverte {
        private final LigneCreance ligne;
        /** Retenue par la sélection : une créance décochée n'est pas compensable. */
        private final boolean retenue;
        private BigDecimal reste;

        private CreanceOuverte(LigneCreance ligne, boolean retenue) {
            this.ligne = ligne;
            this.retenue = retenue;
            this.reste = ligne.getRestant();
        }
    }

    /** Matière d'un bénéficiaire pendant le calcul, avant d'être figée en décompte. */
    private static final class Brouillon {
        private final Long chauffeurId;
        private final List<LigneCotisation> cotisations;
        private final List<CreanceOuverte> creances;
        private final List<DecompteBeneficiaire.Allocation> allocations = new ArrayList<>();
        private final BigDecimal fond;
        private BigDecimal disponible;

        private Brouillon(Long chauffeurId, List<LigneCotisation> cotisations,
                          List<CreanceOuverte> creances) {
            this.chauffeurId = chauffeurId;
            this.cotisations = cotisations;
            this.creances = creances;
            this.fond = cotisations.stream()
                    .map(LigneCotisation::fondRestituable)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            this.disponible = this.fond;
        }
    }
}
