package com.tmk.vtcmanager.infrastructure.document;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PartCollective;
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
import java.util.function.ToDoubleFunction;

/**
 * Décompte de restitution des cotisations en PDF (PDFBox 2.x, A4).
 *
 * <p>Dans l'ordre où on vérifie un arrêté à la main : les cotisations du
 * mois, jour par jour — un jour sans versement se voit ; les dettes, classées
 * en antérieures, collectives et individuelles, avec ce qui en a été réglé et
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
                List<Dette> dettes = sansChauffeur(rassemblerDettes(arrete), arrete, parVehicule);
                dettes(c, dettes, arrete.getPrecedent(), debut, parVehicule);
                recettesAnnulees(c, recettesAnnulees, parVehicule);
                decompte(c, arrete, dettes, debut, parVehicule);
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

        boolean avant(LocalDate debut) {
            return date != null && debut != null && date.isBefore(debut);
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
     * Une contravention individuelle sans conducteur connu rejoint les dettes
     * individuelles ; sur un arrêté par chauffeur elle n'a rien à faire là, ce
     * n'est pas la sienne.
     */
    private static List<Dette> sansChauffeur(List<Dette> dettes, ArreteCompte arrete, boolean parVehicule) {
        List<Dette> resultat = new ArrayList<>();
        for (Dette d : dettes) {
            if (d.collective && d.type == TypeDocumentCreance.CONTRAVENTION
                    && arrete.getContraventionsSansChauffeur().contains(d.documentId)) {
                if (!parVehicule) continue;
                d.collective = false;
                d.sansChauffeur = true;
            }
            resultat.add(d);
        }
        return resultat;
    }

    private static final String TITRE_DETTES = "2. Dettes";
    private static final String TITRE_COLLECTIVES = "Collectives";

    /**
     * Un seul tableau, trois groupes dans l'ordre où les cotisations les
     * règlent : ce qui traînait d'avant la période, puis ce que l'équipe doit
     * ensemble, puis ce que chaque chauffeur doit en propre. Chaque dette n'est que dans un groupe, pour que les sous-totaux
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
            boolean avant = d.avant(debut);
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
        if (!collectives.isEmpty()) groupeDettes(c, TITRE_COLLECTIVES, collectives, parVehicule);
        groupeDettes(c, "Individuelles", individuelles, parVehicule);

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
                    libelleDocument(d.type));
            c.texte(REGULAR, 9.5f, COL_TIERS, d.sansChauffeur ? "Sans chauffeur"
                    // Dans son groupe, la dette collective n'a personne à nommer.
                    : parVehicule && d.collective ? (titre.equals(TITRE_COLLECTIVES) ? "" : "Dette collective")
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
    private record Part(String nom, double cotisations, double anterieures, double collectives,
                        double individuelles, double autres, double verse, double reste) {
    }

    /** Une colonne du décompte : son titre, sa valeur, et le bord droit où elle se cale. */
    private record Colonne(String titre, ToDoubleFunction<Part> valeur, float droite) {
    }

    /**
     * Une ligne par chauffeur : ses cotisations, moins tout ce qu'il doit —
     * antérieures, sa part des collectives, individuelles. S'il reste quelque
     * chose on le lui verse ; s'il en manque, c'est son reste dû. Les totaux
     * retombent sur la colonne « Montant » du tableau des dettes.
     */
    private void decompte(Curseur c, ArreteCompte arrete, List<Dette> dettes, LocalDate debut,
                          boolean parVehicule) throws IOException {
        List<ReglementArrete> equipe = equipe(arrete);
        List<Part> parts = parts(arrete, dettes, equipe, debut, parVehicule);
        if (parts.isEmpty()) return;
        List<Colonne> colonnes = colonnes(parts, arrete.getId() == null ? "= À verser" : "= Versé");

        c.y -= 10;
        c.saut(90 + 18 * parts.size());
        titreSection(c, parts.size() > 1 ? "4. Décompte par chauffeur" : "4. Décompte");
        c.texte(BOLD, TITRE_COLONNE, MARGE + 4, "Chauffeur");
        for (Colonne col : colonnes) c.texteDroite(BOLD, TITRE_COLONNE, col.droite, col.titre);
        c.y -= 4;
        c.trait();
        c.y -= INTERLIGNE + 1;

        for (Part p : parts) {
            c.saut(INTERLIGNE);
            rangeeDecompte(c, REGULAR, p, colonnes);
        }
        if (parts.size() > 1) {
            c.saut(INTERLIGNE + 4);
            c.bande(FOND_TOTAL);
            rangeeDecompte(c, BOLD, new Part("Total de l'arrêté",
                    parts.stream().mapToDouble(Part::cotisations).sum(),
                    parts.stream().mapToDouble(Part::anterieures).sum(),
                    parts.stream().mapToDouble(Part::collectives).sum(),
                    parts.stream().mapToDouble(Part::individuelles).sum(),
                    parts.stream().mapToDouble(Part::autres).sum(),
                    parts.stream().mapToDouble(Part::verse).sum(),
                    parts.stream().mapToDouble(Part::reste).sum()), colonnes);
        }
        c.y -= 2;
        c.couleur(Color.GRAY);
        c.ligne(ITALIQUE, 8.5f, MARGE, "Montants en FCFA. Cotisations moins dettes : s'il en reste, on le verse au chauffeur ;");
        c.ligne(ITALIQUE, 8.5f, MARGE, "s'il en manque, c'est son reste dû, reporté sur l'arrêté suivant.");
        if (parts.stream().anyMatch(p -> p.autres != 0)) {
            c.ligne(ITALIQUE, 8.5f, MARGE,
                    "Autres : ce que ce chauffeur a réglé pour un collègue ou pour le véhicule.");
        }
        if (parts.stream().anyMatch(p -> p.autres < 0)) {
            c.ligne(ITALIQUE, 8.5f, MARGE,
                    "Un montant négatif est l'aide reçue d'un collègue, faute de cotisations suffisantes.");
        }
        c.couleur(Color.BLACK);
    }

    private static final float TITRE_COLONNE = 8.5f;

    /**
     * Les déductions nulles pour tous n'ont pas de colonne, sauf les
     * individuelles, que l'on s'attend toujours à lire. Les autres se
     * calent de la droite vers la gauche, chacune à la largeur de son titre,
     * pour laisser au nom toute la place qui reste.
     */
    private static List<Colonne> colonnes(List<Part> parts, String titreVerse) throws IOException {
        Map<String, ToDoubleFunction<Part>> deductions = new LinkedHashMap<>();
        deductions.put("– Antérieures", Part::anterieures);
        deductions.put("– Collectives", Part::collectives);
        deductions.put("– Individuelles", Part::individuelles);
        deductions.put("– Autres", Part::autres);
        deductions.entrySet().removeIf(e -> !e.getKey().equals("– Individuelles")
                && parts.stream().noneMatch(p -> e.getValue().applyAsDouble(p) != 0));

        Map<String, ToDoubleFunction<Part>> toutes = new LinkedHashMap<>();
        toutes.put("Cotisations", Part::cotisations);
        toutes.putAll(deductions);
        toutes.put(titreVerse, Part::verse);
        toutes.put("Reste dû", Part::reste);

        List<String> titres = new ArrayList<>(toutes.keySet());
        List<Colonne> colonnes = new ArrayList<>();
        float droite = DROITE - 4;
        for (int i = titres.size() - 1; i >= 0; i--) {
            String titre = titres.get(i);
            colonnes.add(0, new Colonne(titre, toutes.get(titre), droite));
            droite -= Math.max(largeur(BOLD, TITRE_COLONNE, titre), 44) + (titres.size() > 6 ? 8 : 16);
        }
        return colonnes;
    }

    /** Les chauffeurs qui ont cotisé : ceux entre qui se partagent les dettes collectives. */
    private static List<ReglementArrete> equipe(ArreteCompte arrete) {
        return arrete.getReglements().stream()
                .filter(r -> r.getChauffeurId() != null && montant(r.getTotalCotisations()) > 0)
                .toList();
    }

    /** Ce qu'un chauffeur doit en entrant dans l'arrêté, et ce qui en a été réglé. */
    private static final class Compte {
        String nom;
        double anterieures;
        double collectives;
        double individuelles;
        double regle;

        double reste() {
            return anterieures + collectives + individuelles - regle;
        }
    }

    /**
     * Les bénéficiaires, puis ceux qui doivent sans avoir cotisé. Chaque dette
     * se lit chez son débiteur, pour tout ce qu'il en devait, et chacun porte sa
     * part des dettes collectives.
     *
     * <p>Les arrêtés antérieurs au détail des parts les partageaient à égalité
     * entre ceux qui avaient cotisé, un collègue complétant au besoin : ce qu'il
     * a payé s'y lit dans « Autres », en plus chez lui et en moins chez l'autre.
     * Ce que personne ne porte fait une ligne « Équipe ».</p>
     */
    private List<Part> parts(ArreteCompte arrete, List<Dette> dettes, List<ReglementArrete> equipe,
                             LocalDate debut, boolean parVehicule) {
        Map<Long, Compte> comptes = new LinkedHashMap<>();
        for (ReglementArrete r : arrete.getReglements()) {
            comptes.computeIfAbsent(r.getChauffeurId(), k -> new Compte()).nom = r.getChauffeurNom();
        }
        Compte orphelin = new Compte();
        Compte commun = new Compte();
        // Dettes collectives d'un arrêté sans le détail des parts.
        double ancienAvant = 0, ancienPeriode = 0, ancienAvantRegle = 0, ancienPeriodeRegle = 0;
        int nbAnciennes = 0;
        for (Dette d : dettes) {
            boolean avant = d.avant(debut);
            if (!d.collective) {
                Compte compte = d.sansChauffeur ? orphelin
                        : comptes.computeIfAbsent(d.chauffeurId, k -> new Compte());
                if (compte.nom == null) compte.nom = d.chauffeurNom;
                if (avant) compte.anterieures += d.montant();
                else compte.individuelles += d.montant();
                compte.regle += d.compense;
                continue;
            }
            if (!parVehicule) continue;
            List<PartCollective> parts = arrete.getPartsCollectives().stream()
                    .filter(p -> p.getDocument() == d.type && p.getDocumentId().equals(d.documentId))
                    .toList();
            if (arrete.getPartsCollectives().isEmpty()) {
                nbAnciennes++;
                if (avant) {
                    ancienAvant += d.montant();
                    ancienAvantRegle += d.compense;
                } else {
                    ancienPeriode += d.montant();
                    ancienPeriodeRegle += d.compense;
                }
                continue;
            }
            double nonPartage = d.montant();
            for (PartCollective p : parts) {
                Compte compte = comptes.computeIfAbsent(p.getChauffeurId(), k -> new Compte());
                if (compte.nom == null) compte.nom = p.getChauffeurNom();
                double part = montant(p.part());
                if (avant) compte.anterieures += part;
                else compte.collectives += part;
                compte.regle += montant(p.getRegle());
                nonPartage -= part;
            }
            if (avant) commun.anterieures += nonPartage;
            else commun.collectives += nonPartage;
        }

        // Seul à avoir cotisé, il ne doit que ce qu'il a réglé : le reste
        // demeure à l'équipe, pour ne pas charger l'un de tout.
        int n = equipe.size();
        double partageAvant = n > 1 ? ancienAvant : n == 1 ? ancienAvantRegle : 0;
        double partagePeriode = n > 1 ? ancienPeriode : n == 1 ? ancienPeriodeRegle : 0;
        commun.anterieures += ancienAvant - partageAvant;
        commun.collectives += ancienPeriode - partagePeriode;

        List<Part> parts = new ArrayList<>();
        for (ReglementArrete r : arrete.getReglements()) {
            Compte compte = comptes.remove(r.getChauffeurId());
            if (compte == null) continue;
            // Un arrêté ancien n'a pas le détail de ses dettes : son report fait foi.
            double propres = dettes.stream()
                    .filter(d -> !d.collective && r.getChauffeurId().equals(d.chauffeurId))
                    .mapToDouble(d -> d.reste).sum();
            compte.individuelles += Math.max(0, montant(r.getReliquatReporte()) - propres);
            int rang = nbAnciennes > 0 ? equipe.indexOf(r) : -1;
            if (rang >= 0) {
                compte.anterieures += partEgale(partageAvant, rang, n);
                compte.collectives += partEgale(partagePeriode, rang, n);
                compte.regle += partEgale(ancienAvantRegle, rang, n) + partEgale(ancienPeriodeRegle, rang, n);
            }
            double autres = montant(r.getTotalCreancesCompensees()) - compte.regle;
            // Les arrondis, dette par dette, ne sont pas une aide : ils restent
            // dans la part.
            if (rang >= 0 && Math.abs(autres) < nbAnciennes * n) {
                if (ancienPeriode > 0) compte.collectives += autres;
                else compte.anterieures += autres;
                compte.regle += autres;
                autres = 0;
            }
            parts.add(part(nomChauffeur(r.getChauffeurId(), compte.nom), montant(r.getTotalCotisations()),
                    compte, autres, montant(r.getMontantNet())));
        }
        // Sans cotisation, ce qui a été réglé de ses dettes l'a été par un collègue.
        comptes.forEach((id, compte) ->
                parts.add(part(nomChauffeur(id, compte.nom), 0, compte, 0 - compte.regle, 0)));
        // De même pour les contraventions dont on ne connaît pas le conducteur.
        if (orphelin.anterieures + orphelin.individuelles > 0) {
            parts.add(part("Sans chauffeur", 0, orphelin, 0 - orphelin.regle, 0));
        }
        if (commun.reste() > 0) parts.add(part("Équipe", 0, commun, 0, 0));
        return parts;
    }

    private static Part part(String nom, double cotisations, Compte compte, double autres, double verse) {
        return new Part(nom, cotisations, compte.anterieures, compte.collectives, compte.individuelles,
                autres, verse, compte.reste());
    }

    /** Part {@code i} sur {@code n}, au franc ; la dernière prend le reste de la division. */
    private static double partEgale(double total, int i, int n) {
        double part = Math.floor(total / n);
        return i < n - 1 ? part : total - part * (n - 1);
    }

    private void rangeeDecompte(Curseur c, PDFont font, Part p, List<Colonne> colonnes) throws IOException {
        Colonne premiere = colonnes.get(0);
        float place = premiere.droite - largeur(BOLD, TITRE_COLONNE, premiere.titre) - 6 - (MARGE + 4);
        String nom = p.nom;
        while (nom.length() > 3 && largeur(font, 9.5f, nom) > place) {
            nom = tronquer(nom, nom.length() - 1);
        }
        c.texte(font, 9.5f, MARGE + 4, nom);
        for (int i = 0; i < colonnes.size(); i++) {
            // Le montant versé est la réponse que l'on cherche : toujours en gras.
            boolean verse = i == colonnes.size() - 2;
            c.texteDroite(verse ? BOLD : font, 9.5f, colonnes.get(i).droite,
                    montantFormat.format(colonnes.get(i).valeur.applyAsDouble(p)));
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
                "Les cotisations sont un dépôt gardé pour le chauffeur : elles règlent ses dettes, et le surplus lui est versé.");
        c.ligne(REGULAR, 8.5f, MARGE, collectives && parVehicule
                ? "Elles règlent d'abord les dettes antérieures, puis les collectives, puis les individuelles."
                : "Elles règlent d'abord les dettes antérieures, puis les autres, de la plus ancienne à la plus récente.");
        c.ligne(REGULAR, 8.5f, MARGE,
                "Le montant d'une dette est ce qu'il restait à payer avant l'arrêté.");
        if (collectives && parVehicule) {
            c.ligne(REGULAR, 8.5f, MARGE,
                    "Les dettes collectives se partagent à parts égales entre les chauffeurs.");
        }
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
