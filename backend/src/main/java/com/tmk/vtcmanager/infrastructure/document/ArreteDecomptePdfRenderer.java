package com.tmk.vtcmanager.infrastructure.document;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.recette.LigneRecette;
import com.tmk.vtcmanager.application.ports.document.ArreteDocumentRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Décompte de restitution des cotisations en PDF (PDFBox 2.x, A4).
 *
 * <p>Dans l'ordre où on vérifie un arrêté à la main : les cotisations du
 * mois, jour par jour — un jour sans versement se voit ; les dettes, classées
 * en antérieures, individuelles et collectives, avec ce qui en a été réglé et
 * ce qu'il en reste ; les recettes
 * annulées avec leur motif, qui expliquent un jour non réclamé ; puis le
 * décompte, une ligne par chauffeur, qui tire le montant versé des tableaux.
 * Le document peut courir sur plusieurs pages.</p>
 */
@Component
public class ArreteDecomptePdfRenderer implements ArreteDocumentRenderer {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("EEE dd/MM/yyyy", Locale.FRENCH);
    private static final PDFont REGULAR = PDType1Font.HELVETICA;
    private static final PDFont BOLD = PDType1Font.HELVETICA_BOLD;
    private static final PDFont ITALIQUE = PDType1Font.HELVETICA_OBLIQUE;
    private static final float MARGE = 50;
    private static final float DROITE = 545;
    private static final float HAUT = 800;
    private static final float BAS = 60;
    private static final float INTERLIGNE = 14;

    // Colonnes du tableau des dettes.
    private static final float COL_TYPE = 135;
    private static final float COL_TIERS = 220;
    private static final float COL_MONTANT = 400;
    private static final float COL_COMPENSE = 475;
    // Colonnes du décompte : calées à droite, elles s'ajoutent vers la gauche.
    private static final float COL_VERSE = 485;
    private static final float PAS_DECOMPTE = 67;
    private static final Color FOND_GROUPE = new Color(0xF0, 0xF0, 0xF0);
    private static final Color FOND_TOTAL = new Color(0xDD, 0xDD, 0xDD);
    // Colonnes du tableau des recettes annulées.
    private static final float COL_MONTANT_ANNULE = 320;
    private static final float COL_MOTIF = 335;

    private final DecimalFormat montantFormat;

    public ArreteDecomptePdfRenderer() {
        DecimalFormatSymbols symboles = new DecimalFormatSymbols(Locale.FRANCE);
        symboles.setGroupingSeparator(' ');
        montantFormat = new DecimalFormat("#,##0", symboles);
    }

    @Override
    public byte[] renderDecomptePdf(ArreteCompte arrete, List<LigneRecette> recettesAnnulees) {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            try (Curseur c = new Curseur(document)) {
                boolean parVehicule = arrete.getPerimetre() == PerimetreArrete.VEHICULE;
                LocalDate debut = arrete.debutMois();
                LocalDate fin = arrete.finMois();

                entete(c, arrete, debut, fin);
                cotisations(c, arrete, debut, fin, parVehicule);
                List<Dette> dettes = parChauffeur(rassemblerDettes(arrete), arrete, parVehicule);
                dettes(c, dettes, arrete.getPrecedent(), debut, parVehicule);
                recettesAnnulees(c, recettesAnnulees, parVehicule);
                decompte(c, arrete, dettes, parVehicule);
                notes(c, parVehicule, dettes.stream().anyMatch(d -> d.collective));
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Échec de génération du décompte PDF", e);
        }
    }

    private void entete(Curseur c, ArreteCompte arrete, LocalDate debut, LocalDate fin) throws IOException {
        c.ligne(BOLD, 16, MARGE, "Décompte de restitution des cotisations");
        c.y -= 6;
        // Sans identifiant, c'est l'aperçu d'un arrêté pas encore validé : il
        // ne doit pas pouvoir passer pour un décompte arrêté.
        if (arrete.getId() == null) {
            c.ligne(BOLD, 11, MARGE, "*** APERÇU — arrêté non encore validé ***");
        } else {
            c.ligne(REGULAR, 10, MARGE, "Référence : " + valeur(arrete.getReference()));
        }
        c.ligne(REGULAR, 10, MARGE,
                (arrete.getPerimetre() == PerimetreArrete.VEHICULE ? "Véhicule : " : "Chauffeur : ")
                        + valeur(arrete.getPerimetreLibelle()));
        c.ligne(REGULAR, 10, MARGE,
                "Période : du " + date(debut) + " au " + date(fin)
                        + (arrete.getId() == null ? "   |   Édité le : " : "   |   Arrêté le : ")
                        + date(arrete.getDateArrete()));
        if (arrete.getStatut() != null && arrete.getStatut().name().equals("ANNULE")) {
            c.y -= 4;
            c.ligne(BOLD, 11, MARGE, "*** ARRÊTÉ ANNULÉ ***");
        }
        c.y -= 10;
    }

    // ── 1. Cotisations ──────────────────────────────────────────────────

    /**
     * Chaque jour de la période, versé ou non : c'est le jour vide que le
     * chauffeur conteste, et une liste des seuls versements le cache. Un jour
     * où plusieurs chauffeurs du véhicule ont cotisé compte une ligne chacun.
     */
    private void cotisations(Curseur c, ArreteCompte arrete, LocalDate debut, LocalDate fin,
                             boolean parVehicule) throws IOException {
        Map<LocalDate, List<LigneArrete>> parJour = new TreeMap<>(Comparator.nullsLast(Comparator.naturalOrder()));
        arrete.getLignes().stream()
                .filter(l -> l.getDocument() == TypeDocumentCreance.COTISATION && l.getSens() == SensArrete.CREDIT)
                .sorted(Comparator.comparing(LigneArrete::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(l -> parJour.computeIfAbsent(l.getDateDocument(), k -> new ArrayList<>()).add(l));
        if (debut != null && fin != null) {
            for (LocalDate j = debut; !j.isAfter(fin); j = j.plusDays(1)) {
                parJour.putIfAbsent(j, List.of());
            }
        }

        String titre = "1. Cotisations versées";
        titreSection(c, titre);
        enteteCotisations(c, parVehicule);

        double total = 0;
        int nombre = 0;
        for (Map.Entry<LocalDate, List<LigneArrete>> jour : parJour.entrySet()) {
            if (jour.getValue().isEmpty()) {
                if (c.saut(INTERLIGNE)) suiteCotisations(c, titre, parVehicule);
                c.texte(REGULAR, 9.5f, MARGE, jourLibelle(jour.getKey()));
                c.couleur(Color.GRAY);
                c.texte(ITALIQUE, 9, 160, "Pas de cotisation versée ce jour");
                c.couleur(Color.BLACK);
                c.y -= INTERLIGNE;
                continue;
            }
            for (LigneArrete l : jour.getValue()) {
                if (c.saut(INTERLIGNE)) suiteCotisations(c, titre, parVehicule);
                c.texte(REGULAR, 9.5f, MARGE, jourLibelle(jour.getKey()));
                c.texte(REGULAR, 9.5f, 160, tronquer(tiers(l.getChauffeurNom(),
                        l.getImmatriculation(), parVehicule), 45));
                c.texteDroite(REGULAR, 9.5f, DROITE, montantFormat.format(montant(l.getMontant())));
                c.y -= INTERLIGNE;
                total += montant(l.getMontant());
                nombre++;
            }
        }

        ligneTotal(c, "Total des cotisations (" + nombre + (nombre > 1 ? " versements)" : " versement)"),
                total);
    }

    private void suiteCotisations(Curseur c, String titre, boolean parVehicule) throws IOException {
        c.ligne(BOLD, 10, MARGE, titre + " (suite)");
        enteteCotisations(c, parVehicule);
    }

    private void enteteCotisations(Curseur c, boolean parVehicule) throws IOException {
        c.texte(BOLD, 9.5f, MARGE, "Date");
        c.texte(BOLD, 9.5f, 160, parVehicule ? "Chauffeur" : "Véhicule");
        c.texteDroite(BOLD, 9.5f, DROITE, "Montant");
        c.y -= 4;
        c.trait();
        c.y -= INTERLIGNE;
    }

    // ── 2. Dettes ───────────────────────────────────────────────────────

    /** Une dette du tableau : ce que l'arrêté en a réglé et ce qu'il en reste. */
    private static final class Dette {
        LocalDate date;
        TypeDocumentCreance type;
        Long documentId;
        Long chauffeurId;
        String chauffeurNom;
        String immatriculation;
        /** Due par l'équipe du véhicule : aucun chauffeur ne la porte seul. */
        boolean collective;
        /** Part d'un chauffeur dans une dette collective : « 1/2 ». Null si la dette est entière. */
        String fraction;
        /** Contravention individuelle dont on ne connaît pas le conducteur. */
        boolean sansChauffeur;
        double compense;
        double reste;

        /**
         * Ce qu'il restait à payer en entrant dans l'arrêté : les versements
         * faits avant n'y sont plus, et compensé + reste dû y retombe toujours.
         */
        double montant() {
            return compense + reste;
        }
    }

    /**
     * Toutes les dettes de l'arrêté, par date : réglées par les cotisations, en
     * partie ou pas du tout. Les lignes compensées (DEBIT) et les dettes
     * restantes se recoupent sur une créance entamée : on les fusionne par
     * document. Pour le reste dû, la dette restante fait foi ; à défaut, le
     * reste figé sur la ligne.
     */
    private static List<Dette> rassemblerDettes(ArreteCompte arrete) {
        Map<String, Dette> dettes = new LinkedHashMap<>();
        for (LigneArrete l : arrete.getLignes()) {
            if (l.getSens() != SensArrete.DEBIT) continue;
            Dette d = dettes.computeIfAbsent(l.getDocument() + ":" + l.getDocumentId(), k -> new Dette());
            d.documentId = l.getDocumentId();
            d.collective = l.getChauffeurId() == null;
            d.chauffeurId = l.getChauffeurId();
            d.type = l.getDocument();
            d.date = l.getDateDocument();
            d.chauffeurNom = l.getChauffeurNom();
            d.immatriculation = l.getImmatriculation();
            d.compense += montant(l.getMontant());
            d.reste = Math.max(d.reste, montant(l.getResteApres()));
        }
        if (arrete.getDettesRestantes() != null) {
            for (DetteRestanteArrete r : arrete.getDettesRestantes()) {
                Dette d = dettes.computeIfAbsent(r.getDocument() + ":" + r.getDocumentId(), k -> {
                    Dette nouvelle = new Dette();
                    nouvelle.documentId = r.getDocumentId();
                    nouvelle.collective = r.getChauffeurId() == null;
                    nouvelle.chauffeurId = r.getChauffeurId();
                    return nouvelle;
                });
                d.type = r.getDocument();
                if (d.date == null) d.date = r.getDateDocument();
                if (d.chauffeurNom == null) d.chauffeurNom = r.getChauffeurNom();
                if (d.immatriculation == null) d.immatriculation = r.getImmatriculation();
                d.reste = montant(r.getReste());
            }
        }

        return dettes.values().stream()
                .sorted(Comparator.comparing((Dette d) -> d.date, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(d -> d.type))
                .toList();
    }

    /**
     * Donne à chaque dette un porteur que le chauffeur comprend.
     *
     * <p>Arrêté par véhicule : une dette collective devient une ligne par
     * chauffeur ayant cotisé, à parts égales — ce qui en est réglé comme ce
     * qu'il en reste. Avec moins de deux cotisants il n'y a pas de partage à
     * montrer : la ligne reste à l'équipe, pour ne pas charger l'un de tout.</p>
     *
     * <p>Une contravention individuelle sans conducteur connu rejoint les dettes
     * individuelles ; sur un arrêté par chauffeur elle n'a rien à faire là, ce
     * n'est pas la sienne.</p>
     */
    private static List<Dette> parChauffeur(List<Dette> dettes, ArreteCompte arrete, boolean parVehicule) {
        List<ReglementArrete> equipe = arrete.getReglements().stream()
                .filter(r -> r.getChauffeurId() != null && montant(r.getTotalCotisations()) > 0)
                .toList();
        List<Dette> resultat = new ArrayList<>();
        for (Dette d : dettes) {
            if (d.collective && d.type == TypeDocumentCreance.CONTRAVENTION
                    && arrete.getContraventionsSansChauffeur().contains(d.documentId)) {
                if (!parVehicule) continue;
                d.collective = false;
                d.sansChauffeur = true;
                resultat.add(d);
            } else if (d.collective && parVehicule && equipe.size() > 1) {
                int n = equipe.size();
                for (int i = 0; i < n; i++) {
                    Dette part = new Dette();
                    part.date = d.date;
                    part.type = d.type;
                    part.documentId = d.documentId;
                    part.immatriculation = d.immatriculation;
                    part.collective = true;
                    part.chauffeurId = equipe.get(i).getChauffeurId();
                    part.chauffeurNom = nomChauffeur(part.chauffeurId, equipe.get(i).getChauffeurNom());
                    part.fraction = "1/" + n;
                    part.compense = partEgale(d.compense, i, n);
                    part.reste = partEgale(d.reste, i, n);
                    resultat.add(part);
                }
            } else {
                resultat.add(d);
            }
        }
        return resultat;
    }

    /** Part {@code i} sur {@code n}, au franc ; la dernière prend le reste de la division. */
    private static double partEgale(double total, int i, int n) {
        double part = Math.floor(total / n);
        return i < n - 1 ? part : total - part * (n - 1);
    }

    private static final String TITRE_DETTES = "2. Dettes";

    /**
     * Un seul tableau, trois groupes : ce qui traînait d'avant la période, puis
     * ce que chaque chauffeur doit en propre, puis ce que l'équipe doit
     * ensemble. Chaque dette n'est que dans un groupe, pour que les sous-totaux
     * s'additionnent. Sans dette collective, son groupe n'apparaît pas.
     *
     * <p>Sur un arrêté par chauffeur, les dettes collectives restent toutes dans
     * leur groupe et hors du total : il ne les règle pas, elles sont rappelées.</p>
     */
    private void dettes(Curseur c, List<Dette> dettes, ArreteCompte precedent, LocalDate debut,
                        boolean parVehicule) throws IOException {
        List<Dette> anterieures = new ArrayList<>();
        List<Dette> individuelles = new ArrayList<>();
        List<Dette> collectives = new ArrayList<>();
        for (Dette d : dettes) {
            boolean avant = d.date != null && debut != null && d.date.isBefore(debut);
            if (avant && (parVehicule || !d.collective)) anterieures.add(d);
            else if (d.collective) collectives.add(d);
            else individuelles.add(d);
        }

        c.y -= 10;
        titreSection(c, TITRE_DETTES);
        if (dettes.isEmpty()) {
            c.couleur(Color.GRAY);
            c.ligne(ITALIQUE, 9.5f, MARGE, "Aucune dette sur la période.");
            c.couleur(Color.BLACK);
            return;
        }
        enteteDettes(c, parVehicule);
        groupeDettes(c, precedent == null ? "Antérieures" : "Antérieures : arrêté du "
                + date(precedent.debutMois()) + " au " + date(precedent.finMois()), anterieures, parVehicule);
        groupeDettes(c, "Individuelles", individuelles, parVehicule);
        if (!collectives.isEmpty()) {
            groupeDettes(c, collectives.get(0).fraction == null ? "Collectives"
                    : "Collectives : partagées à parts égales", collectives, parVehicule);
        }

        List<Dette> comptees = parVehicule ? dettes : dettes.stream().filter(d -> !d.collective).toList();
        c.saut(INTERLIGNE + 4);
        c.bande(FOND_TOTAL);
        c.texte(BOLD, 9.5f, MARGE + 4, parVehicule ? "Total des dettes" : "Total des dettes du chauffeur");
        montantsDettes(c, BOLD, comptees);
        c.y -= INTERLIGNE + 4;
        if (!parVehicule && !collectives.isEmpty()) {
            c.saut(INTERLIGNE);
            c.couleur(Color.GRAY);
            c.ligne(ITALIQUE, 8.5f, MARGE,
                    "Les dettes collectives se règlent à l'arrêté par véhicule : elles ne sont pas déduites ici.");
            c.couleur(Color.BLACK);
        }
    }

    private void groupeDettes(Curseur c, String titre, List<Dette> dettes, boolean parVehicule) throws IOException {
        // La bande ne reste jamais seule en bas de page.
        sautDettes(c, 2 * INTERLIGNE + 4, parVehicule);
        c.bande(FOND_GROUPE);
        c.texte(BOLD, 9.5f, MARGE + 4, titre);
        c.y -= INTERLIGNE + 3;
        if (dettes.isEmpty()) {
            c.couleur(Color.GRAY);
            c.texte(ITALIQUE, 9, MARGE + 4, "Aucune");
            c.couleur(Color.BLACK);
            c.y -= INTERLIGNE + 3;
            return;
        }
        for (Dette d : dettes) {
            sautDettes(c, INTERLIGNE, parVehicule);
            c.texte(REGULAR, 9.5f, MARGE + 4, date(d.date));
            c.texte(REGULAR, 9.5f, COL_TYPE,
                    libelleDocument(d.type) + (d.fraction != null ? " " + d.fraction : ""));
            c.texte(REGULAR, 9.5f, COL_TIERS, d.sansChauffeur ? "Sans chauffeur"
                    : parVehicule && d.chauffeurId == null ? "Équipe du véhicule"
                    : tronquer(tiers(d.chauffeurNom, d.immatriculation, parVehicule), 26));
            montantsDettes(c, REGULAR, List.of(d));
            c.y -= INTERLIGNE;
        }
        // Le sous-total d'une seule dette ne ferait que la répéter.
        if (dettes.size() > 1) {
            sautDettes(c, INTERLIGNE, parVehicule);
            c.texte(BOLD, 9.5f, COL_TIERS, "Sous-total");
            montantsDettes(c, BOLD, dettes);
            c.y -= INTERLIGNE;
        }
        c.y -= 3;
    }

    private void montantsDettes(Curseur c, PDFont font, List<Dette> dettes) throws IOException {
        double reste = dettes.stream().mapToDouble(d -> d.reste).sum();
        c.texteDroite(font, 9.5f, COL_MONTANT, montantFormat.format(dettes.stream().mapToDouble(Dette::montant).sum()));
        c.texteDroite(font, 9.5f, COL_COMPENSE, montantFormat.format(dettes.stream().mapToDouble(d -> d.compense).sum()));
        c.texteDroite(reste > 0 ? BOLD : font, 9.5f, DROITE - 4, montantFormat.format(reste));
    }

    private void sautDettes(Curseur c, float hauteur, boolean parVehicule) throws IOException {
        if (!c.saut(hauteur)) return;
        c.ligne(BOLD, 10, MARGE, TITRE_DETTES + " (suite)");
        enteteDettes(c, parVehicule);
    }

    private void enteteDettes(Curseur c, boolean parVehicule) throws IOException {
        c.texte(BOLD, 9.5f, MARGE + 4, "Date");
        c.texte(BOLD, 9.5f, COL_TYPE, "Type");
        c.texte(BOLD, 9.5f, COL_TIERS, parVehicule ? "Chauffeur" : "Véhicule");
        c.texteDroite(BOLD, 9.5f, COL_MONTANT, "Montant");
        c.texteDroite(BOLD, 9.5f, COL_COMPENSE, "Compensé");
        c.texteDroite(BOLD, 9.5f, DROITE - 4, "Reste dû");
        c.y -= 4;
        c.trait();
        c.y -= INTERLIGNE + 1;
    }

    private static String libelleDocument(TypeDocumentCreance type) {
        return switch (type) {
            case RECETTE -> "Recette";
            case PENALITE -> "Pénalité";
            case CONTRAVENTION -> "Contravention";
            case COTISATION -> "Cotisation";
        };
    }

    // ── 3. Recettes annulées ────────────────────────────────────────────

    /**
     * Les recettes de la période annulées, avec le motif saisi à l'annulation.
     * Elles ne pèsent pas dans le calcul ; sans elles, le chauffeur ne
     * comprend pas pourquoi un jour travaillé n'apparaît pas parmi les dettes.
     * Le motif peut courir sur plusieurs lignes.
     */
    private void recettesAnnulees(Curseur c, List<LigneRecette> recettes, boolean parVehicule) throws IOException {
        String titre = "3. Recettes annulées";
        c.y -= 10;
        titreSection(c, titre);
        if (recettes == null || recettes.isEmpty()) {
            c.couleur(Color.GRAY);
            c.ligne(ITALIQUE, 9.5f, MARGE, "Aucune recette annulée sur la période.");
            c.couleur(Color.BLACK);
            return;
        }
        enteteRecettesAnnulees(c, parVehicule);

        for (LigneRecette r : recettes) {
            String texteMotif = encodable(valeur(r.getMotifAnnulation()), REGULAR);
            List<String> motif = decouper(texteMotif, REGULAR, 9.5f, DROITE - COL_MOTIF);
            if (c.saut(motif.size() * INTERLIGNE)) {
                c.ligne(BOLD, 10, MARGE, titre + " (suite)");
                enteteRecettesAnnulees(c, parVehicule);
            }
            c.texte(REGULAR, 9.5f, MARGE, date(r.getDateRecette()));
            c.texte(REGULAR, 9.5f, COL_TYPE, tronquer(tiers(r.getChauffeurNom(),
                    r.getVehiculeImmatriculation(), parVehicule), 24));
            c.texteDroite(REGULAR, 9.5f, COL_MONTANT_ANNULE,
                    r.getMontantAttendu() != null ? montantFormat.format(montant(r.getMontantAttendu())) : "—");
            for (String ligne : motif) {
                c.texte(REGULAR, 9.5f, COL_MOTIF, ligne);
                c.y -= INTERLIGNE;
            }
        }
        c.couleur(Color.GRAY);
        c.ligne(ITALIQUE, 8.5f, MARGE, "Une recette annulée n'est pas due : elle n'entre pas dans le décompte.");
        c.couleur(Color.BLACK);
    }

    private void enteteRecettesAnnulees(Curseur c, boolean parVehicule) throws IOException {
        c.texte(BOLD, 9.5f, MARGE, "Date");
        c.texte(BOLD, 9.5f, COL_TYPE, parVehicule ? "Chauffeur" : "Véhicule");
        c.texteDroite(BOLD, 9.5f, COL_MONTANT_ANNULE, "Montant");
        c.texte(BOLD, 9.5f, COL_MOTIF, "Motif");
        c.y -= 4;
        c.trait();
        c.y -= INTERLIGNE;
    }

    /** Coupe un texte aux espaces pour qu'il tienne dans {@code largeur} ; un mot trop long est coupé net. */
    private static List<String> decouper(String texte, PDFont font, float taille, float largeur) throws IOException {
        List<String> lignes = new ArrayList<>();
        StringBuilder courante = new StringBuilder();
        for (String mot : texte.replaceAll("\\s+", " ").trim().split(" ")) {
            String essai = courante.isEmpty() ? mot : courante + " " + mot;
            if (largeur(font, taille, essai) <= largeur) {
                courante = new StringBuilder(essai);
                continue;
            }
            if (!courante.isEmpty()) lignes.add(courante.toString());
            courante = new StringBuilder(mot);
            while (courante.length() > 1 && largeur(font, taille, courante.toString()) > largeur) {
                int n = courante.length() - 1;
                while (n > 1 && largeur(font, taille, courante.substring(0, n)) > largeur) n--;
                lignes.add(courante.substring(0, n));
                courante = new StringBuilder(courante.substring(n));
            }
        }
        if (!courante.isEmpty() || lignes.isEmpty()) lignes.add(courante.toString());
        return lignes;
    }

    /**
     * Le motif est saisi librement, au téléphone : un emoji ou un caractère
     * hors WinAnsi ferait échouer tout le PDF. On le remplace par « ? ».
     */
    private static String encodable(String texte, PDFont font) {
        StringBuilder sb = new StringBuilder();
        texte.codePoints().forEach(cp -> {
            String car = new String(Character.toChars(cp));
            try {
                font.encode(car);
                sb.append(car);
            } catch (IOException | IllegalArgumentException e) {
                sb.append(Character.isWhitespace(cp) ? " " : "?");
            }
        });
        return sb.toString();
    }

    private static float largeur(PDFont font, float taille, String s) throws IOException {
        return font.getStringWidth(s) / 1000 * taille;
    }

    // ── 4. Décompte ─────────────────────────────────────────────────────

    /** Une ligne du décompte : ce que deviennent les cotisations d'un chauffeur. */
    private record Part(String nom, double cotisations, double sesDettes, double collectives,
                        double autres, double verse, double reste) {
    }

    /**
     * Une ligne par chauffeur, qui se lit comme l'opération : ses cotisations,
     * moins ce qu'elles ont réglé, égale ce qu'on lui verse. À côté, ce qu'il
     * doit encore. Les totaux retombent sur ceux du tableau des dettes.
     */
    private void decompte(Curseur c, ArreteCompte arrete, List<Dette> dettes, boolean parVehicule)
            throws IOException {
        List<Part> parts = parts(arrete, dettes);
        if (parts.isEmpty()) return;
        // Ce que personne ne porte n'est le reste d'aucun chauffeur : sans ces
        // lignes, le total ne retomberait pas sur celui des dettes.
        Map<String, Double> sansPorteur = new LinkedHashMap<>();
        if (parVehicule) {
            dettes.stream().filter(d -> d.chauffeurId == null && d.reste > 0)
                    .forEach(d -> sansPorteur.merge(d.sansChauffeur ? "Sans chauffeur (contraventions)"
                            : "Équipe (dettes collectives)", d.reste, Double::sum));
        }
        double resteSansPorteur = sansPorteur.values().stream().mapToDouble(Double::doubleValue).sum();
        boolean avecCollectives = parts.stream().anyMatch(p -> p.collectives > 0);
        boolean avecAutres = parts.stream().anyMatch(p -> p.autres > 0);

        List<String> titres = new ArrayList<>(List.of("Cotisations", "– Ses dettes"));
        if (avecCollectives) titres.add("– Collectives");
        if (avecAutres) titres.add("– Autres");
        titres.add(arrete.getId() == null ? "= À verser" : "= Versé");
        titres.add("Reste dû");

        c.y -= 10;
        c.saut(90 + 18 * parts.size());
        titreSection(c, parts.size() > 1 ? "4. Décompte par chauffeur" : "4. Décompte");
        c.texte(BOLD, 9, MARGE + 4, "Chauffeur");
        for (int i = 0; i < titres.size(); i++) {
            c.texteDroite(BOLD, 9, colonneDecompte(i, titres.size()), titres.get(i));
        }
        c.y -= 4;
        c.trait();
        c.y -= INTERLIGNE + 1;

        for (Part p : parts) {
            c.saut(INTERLIGNE);
            rangeeDecompte(c, REGULAR, p, avecCollectives, avecAutres);
        }
        for (Map.Entry<String, Double> e : sansPorteur.entrySet()) {
            c.saut(INTERLIGNE);
            c.texte(REGULAR, 9.5f, MARGE + 4, e.getKey());
            c.texteDroite(BOLD, 9.5f, DROITE - 4, montantFormat.format(e.getValue()));
            c.y -= INTERLIGNE + 2;
        }
        if (parts.size() > 1 || resteSansPorteur > 0) {
            c.saut(INTERLIGNE + 4);
            c.bande(FOND_TOTAL);
            rangeeDecompte(c, BOLD, new Part("Total de l'arrêté",
                    parts.stream().mapToDouble(Part::cotisations).sum(),
                    parts.stream().mapToDouble(Part::sesDettes).sum(),
                    parts.stream().mapToDouble(Part::collectives).sum(),
                    parts.stream().mapToDouble(Part::autres).sum(),
                    parts.stream().mapToDouble(Part::verse).sum(),
                    parts.stream().mapToDouble(Part::reste).sum() + resteSansPorteur),
                    avecCollectives, avecAutres);
        }
        c.y -= 2;
        c.couleur(Color.GRAY);
        c.ligne(ITALIQUE, 8.5f, MARGE, "Montants en FCFA. Le reste dû est reporté sur l'arrêté suivant.");
        double partMin = parts.stream().filter(p -> p.cotisations > 0).mapToDouble(Part::collectives).min().orElse(0);
        double partMax = parts.stream().mapToDouble(Part::collectives).max().orElse(0);
        // Un écart de quelques francs vient des arrondis, pas d'un manque.
        if (partMax - partMin >= 10) {
            c.ligne(ITALIQUE, 8.5f, MARGE,
                    "Collectives : quand un chauffeur n'a pas assez de cotisations pour sa part, son collègue complète.");
        }
        if (avecAutres) {
            c.ligne(ITALIQUE, 8.5f, MARGE,
                    "Autres : dettes de collègues ou du véhicule réglées avec les cotisations de ce chauffeur.");
        }
        c.couleur(Color.BLACK);
    }

    /**
     * Les bénéficiaires, puis les débiteurs sans cotisation : un chauffeur qui
     * n'a rien déposé doit aussi voir ce qu'il lui reste à payer.
     *
     * <p>Une dette porte son débiteur, pas le fonds qui l'a réglée. Chacun
     * éteignant d'abord les siennes, ce que son fonds a réglé au-delà est allé
     * aux dettes collectives (part consignée) puis à celles des autres.</p>
     */
    private List<Part> parts(ArreteCompte arrete, List<Dette> dettes) {
        Map<Long, Double> regle = new LinkedHashMap<>();
        Map<Long, Double> reste = new LinkedHashMap<>();
        Map<Long, Double> resteCollectif = new LinkedHashMap<>();
        Map<Long, String> noms = new LinkedHashMap<>();
        // Sans dette collective, ce qui est consigné comme tel a réglé des
        // contraventions sans chauffeur : c'est une aide, pas une part.
        boolean collectif = dettes.stream().anyMatch(d -> d.collective);
        for (Dette d : dettes) {
            if (d.chauffeurId == null) continue;
            noms.putIfAbsent(d.chauffeurId, d.chauffeurNom);
            if (d.collective) {
                resteCollectif.merge(d.chauffeurId, d.reste, Double::sum);
                continue;
            }
            regle.merge(d.chauffeurId, d.compense, Double::sum);
            reste.merge(d.chauffeurId, d.reste, Double::sum);
        }
        List<Part> parts = new ArrayList<>();
        for (ReglementArrete r : arrete.getReglements()) {
            Long id = r.getChauffeurId();
            double collectives = collectif ? montant(r.getPartDettesCollectives()) : 0;
            double horsCollectives = montant(r.getTotalCreancesCompensees()) - collectives;
            double sesDettes = Math.min(horsCollectives, regle.getOrDefault(id, 0.0));
            // Un arrêté ancien n'a pas le détail de ses dettes : son report fait foi.
            double du = Math.max(reste.getOrDefault(id, 0.0), montant(r.getReliquatReporte()))
                    + resteCollectif.getOrDefault(id, 0.0);
            parts.add(new Part(nomChauffeur(id, r.getChauffeurNom()), montant(r.getTotalCotisations()),
                    sesDettes, collectives, horsCollectives - sesDettes, montant(r.getMontantNet()), du));
            noms.remove(id);
        }
        noms.forEach((id, nom) ->
                parts.add(new Part(nomChauffeur(id, nom), 0, 0, 0, 0, 0, reste.getOrDefault(id, 0.0))));
        return parts;
    }

    /** Bord droit de la colonne {@code i} sur {@code n} : les deux dernières sont fixes. */
    private static float colonneDecompte(int i, int n) {
        return i == n - 1 ? DROITE - 4 : COL_VERSE - (n - 2 - i) * PAS_DECOMPTE;
    }

    private void rangeeDecompte(Curseur c, PDFont font, Part p, boolean avecCollectives, boolean avecAutres)
            throws IOException {
        List<Double> montants = new ArrayList<>(List.of(p.cotisations, p.sesDettes));
        if (avecCollectives) montants.add(p.collectives);
        if (avecAutres) montants.add(p.autres);
        montants.add(p.verse);
        montants.add(p.reste);
        c.texte(font, 9.5f, MARGE + 4, tronquer(p.nom, 22));
        for (int i = 0; i < montants.size(); i++) {
            // Le montant versé est la réponse que l'on cherche : toujours en gras.
            boolean verse = i == montants.size() - 2;
            c.texteDroite(verse ? BOLD : font, 9.5f, colonneDecompte(i, montants.size()),
                    montantFormat.format(montants.get(i)));
        }
        c.y -= INTERLIGNE + 2;
    }

    // ── Commun ──────────────────────────────────────────────────────────

    /** Titre de section, avec la place pour l'en-tête et une ligne : jamais de titre orphelin en bas de page. */
    private void titreSection(Curseur c, String titre) throws IOException {
        c.saut(60);
        c.ligne(BOLD, 12, MARGE, titre);
        c.y -= 2;
    }

    /** Trait puis ligne de total. */
    private void ligneTotal(Curseur c, String libelle, double total) throws IOException {
        c.saut(24);
        c.y += 6;
        c.trait();
        c.y -= 12;
        c.texte(BOLD, 9.5f, MARGE, libelle);
        c.texteDroite(BOLD, 9.5f, DROITE, montantFormat.format(total));
        c.y -= INTERLIGNE + 4;
    }

    /**
     * Sur un arrêté véhicule, plusieurs chauffeurs se partagent le fonds : on
     * nomme celui de la ligne. Sur un arrêté chauffeur, c'est le véhicule qui
     * varie.
     */
    private String tiers(String chauffeurNom, String immatriculation, boolean parVehicule) {
        return valeur(parVehicule ? chauffeurNom : immatriculation);
    }

    private static String nomChauffeur(Long id, String nom) {
        return nom != null ? nom : "Chauffeur #" + id;
    }

    private void notes(Curseur c, boolean parVehicule, boolean collectives) throws IOException {
        c.saut(70);
        c.y -= 10;
        c.ligne(REGULAR, 8.5f, MARGE,
                "Les cotisations sont un dépôt gardé pour le chauffeur : elles règlent d'abord ses dettes, de la plus ancienne à la plus");
        c.ligne(REGULAR, 8.5f, MARGE, "récente, et le surplus lui est versé.");
        c.ligne(REGULAR, 8.5f, MARGE,
                "Le montant d'une dette est ce qu'il restait à payer avant l'arrêté.");
        if (!parVehicule) return;
        if (collectives) {
            c.ligne(REGULAR, 8.5f, MARGE,
                    "Les dettes collectives se partagent ensuite à parts égales entre les chauffeurs.");
        }
        c.ligne(REGULAR, 8.5f, MARGE,
                "Les cotisations restantes d'un chauffeur peuvent régler la dette d'un collègue du véhicule.");
    }

    private String jourLibelle(LocalDate d) {
        return d != null ? d.format(JOUR) : "—";
    }

    private String date(LocalDate d) {
        return d != null ? d.format(DATE) : "—";
    }

    private String valeur(String s) {
        return s != null && !s.isBlank() ? s : "—";
    }

    private static double montant(BigDecimal b) {
        return b != null ? b.doubleValue() : 0;
    }

    private String tronquer(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 2) + "..";
    }

    /** Position d'écriture courante ; ouvre une nouvelle page quand la place manque. */
    private static final class Curseur implements AutoCloseable {
        private final PDDocument document;
        private PDPageContentStream cs;
        private float y;

        Curseur(PDDocument document) throws IOException {
            this.document = document;
            nouvellePage();
        }

        private void nouvellePage() throws IOException {
            if (cs != null) cs.close();
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            cs = new PDPageContentStream(document, page);
            y = HAUT;
        }

        /** Passe à la page suivante si {@code hauteur} ne tient plus ; vrai si un saut a eu lieu. */
        boolean saut(float hauteur) throws IOException {
            if (y - hauteur >= BAS) return false;
            nouvellePage();
            return true;
        }

        void ligne(PDFont font, float taille, float x, String s) throws IOException {
            texte(font, taille, x, s);
            y -= taille + 5;
        }

        void couleur(Color couleur) throws IOException {
            cs.setNonStrokingColor(couleur);
        }

        /** Bande de couleur derrière la ligne courante, sur toute la largeur du tableau. */
        void bande(Color fond) throws IOException {
            couleur(fond);
            cs.addRect(MARGE, y - 4, DROITE - MARGE, INTERLIGNE);
            cs.fill();
            couleur(Color.BLACK);
        }

        void trait() throws IOException {
            cs.setLineWidth(0.5f);
            cs.moveTo(MARGE, y);
            cs.lineTo(DROITE, y);
            cs.stroke();
        }

        void texte(PDFont font, float taille, float x, String s) throws IOException {
            cs.beginText();
            cs.setFont(font, taille);
            cs.newLineAtOffset(x, y);
            cs.showText(s != null ? s : "");
            cs.endText();
        }

        void texteDroite(PDFont font, float taille, float xDroite, String s) throws IOException {
            String v = s != null ? s : "";
            float largeur = font.getStringWidth(v) / 1000 * taille;
            texte(font, taille, xDroite - largeur, v);
        }

        @Override
        public void close() throws IOException {
            if (cs != null) cs.close();
        }
    }
}
