package com.tmk.vtcmanager.infrastructure.document;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PartCollective;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.arrete.StatutArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import com.tmk.vtcmanager.application.domain.recette.LigneRecette;
import com.tmk.vtcmanager.application.domain.recette.StatutLigneRecette;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Le décompte d'arrêté relu comme du texte : synthèse puis détail des documents. */
@DisplayName("Rendu du décompte d'arrêté PDF")
class ArreteDecomptePdfRendererTest {

    private final ArreteDecomptePdfRenderer renderer = new ArreteDecomptePdfRenderer();

    private static LigneArrete ligne(long id, TypeDocumentCreance type, SensArrete sens, int jour, String montant) {
        return LigneArrete.builder().id(id).document(type).documentId(id).sens(sens)
                .chauffeurId(1L).chauffeurNom("Jean Kouassi").vehiculeId(1L).immatriculation("1234 AB 01")
                .dateDocument(LocalDate.of(2026, 9, jour)).montant(new BigDecimal(montant)).build();
    }

    private static LigneArrete avecReste(LigneArrete l, String reste) {
        l.setResteApres(new BigDecimal(reste));
        return l;
    }

    private static ArreteCompte arrete(PerimetreArrete perimetre, List<LigneArrete> lignes) {
        return ArreteCompte.builder().id(1L).perimetre(perimetre).perimetreId(1L)
                .perimetreLibelle(perimetre == PerimetreArrete.VEHICULE ? "1234 AB 01" : "Jean Kouassi")
                .periodeDebut(LocalDate.of(2026, 9, 1)).periodeFin(LocalDate.of(2026, 9, 30))
                .dateArrete(LocalDate.of(2026, 10, 1)).reference("ARR-2026-0001").statut(StatutArrete.VALIDE)
                .resteNet(BigDecimal.ZERO).lignes(lignes)
                .reglements(List.of(ReglementArrete.builder().chauffeurId(1L).chauffeurNom("Jean Kouassi")
                        .totalCotisations(new BigDecimal("60000")).totalCreancesCompensees(new BigDecimal("25000"))
                        .montantNet(new BigDecimal("35000")).reliquatReporte(new BigDecimal("4000"))
                        .reliquatAnterieur(new BigDecimal("5000")).build()))
                .build();
    }

    private static String texte(byte[] pdf) throws Exception {
        try (PDDocument document = PDDocument.load(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static int pages(byte[] pdf) throws Exception {
        try (PDDocument document = PDDocument.load(pdf)) {
            return document.getNumberOfPages();
        }
    }

    @Test
    @DisplayName("la période couvre le mois entier, même si l'arrêté enregistré porte des bornes resserrées")
    void periodeAuMois() throws Exception {
        ArreteCompte a = arrete(PerimetreArrete.CHAUFFEUR, List.of(
                ligne(1, TypeDocumentCreance.COTISATION, SensArrete.CREDIT, 4, "2000")));
        a.setPeriodeDebut(LocalDate.of(2026, 9, 4));
        a.setPeriodeFin(LocalDate.of(2026, 9, 27));

        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).contains("Période : du 01/09/2026 au 30/09/2026");
    }

    @Test
    @DisplayName("les cotisations sont listées jour par jour, les jours sans versement signalés")
    void cotisationsJourParJour() throws Exception {
        byte[] pdf = renderer.renderDecomptePdf(arrete(PerimetreArrete.VEHICULE, List.of(
                ligne(1, TypeDocumentCreance.COTISATION, SensArrete.CREDIT, 2, "2000"),
                ligne(2, TypeDocumentCreance.COTISATION, SensArrete.CREDIT, 3, "2000"))));

        String texte = texte(pdf);
        assertThat(texte).contains("1. Cotisations versées", "mer. 02/09/2026 Jean Kouassi 2 000",
                "mar. 01/09/2026 Pas de cotisation versée ce jour",
                "mer. 30/09/2026 Pas de cotisation versée ce jour",
                "Total des cotisations (2 versements) 4 000");
        // Ni puce, ni coche, ni croix : elles sont réservées à l'écran.
        assertThat(texte).doesNotContain("•", "✔", "✘");
        // 30 jours : 2 versés, 28 vides.
        assertThat(texte.split("Pas de cotisation versée ce jour", -1)).hasSize(29);
    }

    @Test
    @DisplayName("les dettes sont classées en antérieures, collectives et individuelles, dans un seul tableau")
    void dettesClassees() throws Exception {
        LigneArrete ancienne = avecReste(ligne(2, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 5, "15000"), "4000");
        ancienne.setDateDocument(LocalDate.of(2026, 7, 5));
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE, List.of(
                ancienne, ligne(3, TypeDocumentCreance.CONTRAVENTION, SensArrete.DEBIT, 7, "10000")));
        // La recette entamée figure aussi parmi les dettes restantes : une seule ligne au tableau.
        a.setDettesRestantes(List.of(
                DetteRestanteArrete.builder().document(TypeDocumentCreance.RECETTE).documentId(2L)
                        .chauffeurId(1L).chauffeurNom("Jean Kouassi").dateDocument(LocalDate.of(2026, 7, 5))
                        .montantDu(new BigDecimal("21000")).reste(new BigDecimal("4000")).build(),
                DetteRestanteArrete.builder().document(TypeDocumentCreance.CONTRAVENTION).documentId(9L)
                        .dateDocument(LocalDate.of(2026, 8, 2)).reste(new BigDecimal("2000")).build(),
                DetteRestanteArrete.builder().document(TypeDocumentCreance.CONTRAVENTION).documentId(10L)
                        .dateDocument(LocalDate.of(2026, 9, 25))
                        .montantDu(new BigDecimal("3000")).reste(new BigDecimal("3000")).build()));
        assertThat(texte(renderer.renderDecomptePdf(a))).contains("Antérieures").doesNotContain("Antérieures :");

        // Bornes resserrées d'un arrêté ancien : le titre couvre quand même le mois.
        a.setPrecedent(ArreteCompte.builder().periodeDebut(LocalDate.of(2026, 8, 3))
                .periodeFin(LocalDate.of(2026, 8, 28)).build());
        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).containsSubsequence("2. Dettes", "Montant Compensé Reste dû",
                "Antérieures : arrêté du 01/08/2026 au 31/08/2026",
                // 21 000 réclamés, 2 000 payés avant l'arrêté : il restait 19 000 à payer.
                "05/07/2026 Recette Jean Kouassi 19 000 15 000 4 000",
                "02/08/2026 Contravention Dette collective 2 000 0 2 000",
                "Sous-total 21 000 15 000 6 000",
                "Collectives", "25/09/2026 Contravention 3 000 0 3 000",
                "Individuelles", "07/09/2026 Contravention Jean Kouassi 10 000 10 000 0",
                "Total des dettes 34 000 25 000 9 000",
                // Le décompte retombe sur les mêmes totaux.
                "Cotisations – Antérieures – Collectives – Individuelles = Versé Reste dû",
                "Jean Kouassi 60 000 19 000 0 10 000 35 000 4 000",
                "Équipe 0 2 000 3 000 0 0 5 000",
                "Total de l'arrêté 60 000 21 000 3 000 10 000 35 000 9 000");
        assertThat(texte.split("05/07/2026 Recette", -1)).hasSize(2);
    }

    @Test
    @DisplayName("le décompte d'un seul chauffeur tient sur une ligne, sans total qui la répète")
    void calculLisible() throws Exception {
        ArreteCompte a = arrete(PerimetreArrete.CHAUFFEUR, List.of(
                avecReste(ligne(2, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 5, "25000"), "4000")));

        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).containsSubsequence("1. Cotisations", "2. Dettes", "4. Décompte",
                "Chauffeur Cotisations – Individuelles = Versé Reste dû",
                "Jean Kouassi 60 000 29 000 35 000 4 000");
        assertThat(texte).doesNotContain("Total de l'arrêté", "– Collectives", "– Autres");

        a.setId(null);
        assertThat(texte(renderer.renderDecomptePdf(a))).contains("= À verser");
    }

    @Test
    @DisplayName("un mois de cotisations et de dettes déborde sur une page suivante sans rien perdre")
    void multiPages() throws Exception {
        List<LigneArrete> lignes = new ArrayList<>();
        for (int j = 1; j <= 30; j++) {
            lignes.add(ligne(j, TypeDocumentCreance.COTISATION, SensArrete.CREDIT, j, "2000"));
            lignes.add(ligne(100 + j, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, j, "500"));
        }
        byte[] pdf = renderer.renderDecomptePdf(arrete(PerimetreArrete.CHAUFFEUR, lignes));

        String texte = texte(pdf);
        assertThat(pages(pdf)).isGreaterThan(1);
        assertThat(texte).contains("Total des cotisations (30 versements) 60 000",
                "Total des dettes du chauffeur 15 000 15 000 0", "1234 AB 01", "4. Décompte");
        assertThat(texte).doesNotContain("Pas de cotisation versée ce jour");
    }

    private static LigneRecette recetteAnnulee(int jour, String montant, String motif) {
        return LigneRecette.builder().id((long) jour).chauffeurId(1L).chauffeurNom("Jean Kouassi")
                .vehiculeImmatriculation("1234 AB 01").dateRecette(LocalDate.of(2026, 9, jour))
                .montantAttendu(montant != null ? new BigDecimal(montant) : null)
                .statut(StatutLigneRecette.ANNULEE).motifAnnulation(motif).build();
    }

    @Test
    @DisplayName("les recettes annulées sont listées avec leur motif, entre les dettes et le décompte")
    void recettesAnnulees() throws Exception {
        String motifLong = "Véhicule au garage toute la journée suite à une panne d'embrayage constatée "
                + "le matin par le chauffeur, recette non due";
        byte[] pdf = renderer.renderDecomptePdf(arrete(PerimetreArrete.VEHICULE, List.of(
                        ligne(1, TypeDocumentCreance.COTISATION, SensArrete.CREDIT, 2, "2000"))),
                List.of(recetteAnnulee(8, "21000", "Jour férié 🎉"),
                        recetteAnnulee(15, null, motifLong)));

        String texte = texte(pdf);
        assertThat(texte).contains("3. Recettes annulées", "Motif",
                "08/09/2026 Jean Kouassi 21 000 Jour férié ?",
                "15/09/2026 Jean Kouassi — Véhicule au garage",
                "recette non due",
                "Une recette annulée n'est pas due");
        assertThat(texte.indexOf("2. Dettes")).isLessThan(texte.indexOf("3. Recettes annulées"));
        assertThat(texte.indexOf("3. Recettes annulées")).isLessThan(texte.indexOf("4. Décompte"));
    }

    @Test
    @DisplayName("sans recette annulée, la section le dit")
    void aucuneRecetteAnnulee() throws Exception {
        String texte = texte(renderer.renderDecomptePdf(arrete(PerimetreArrete.CHAUFFEUR, List.of())));
        assertThat(texte).contains("3. Recettes annulées", "Aucune recette annulée sur la période.");
    }

    private static LigneArrete collective(long id, int jour, String montant) {
        LigneArrete l = ligne(id, TypeDocumentCreance.CONTRAVENTION, SensArrete.DEBIT, jour, montant);
        l.setChauffeurId(null);
        l.setChauffeurNom(null);
        return l;
    }

    private static ReglementArrete reglement(long id, String nom, String regle, String part, String net) {
        return ReglementArrete.builder().chauffeurId(id).chauffeurNom(nom)
                .totalCotisations(new BigDecimal("60000")).totalCreancesCompensees(new BigDecimal(regle))
                .partDettesCollectives(new BigDecimal(part)).montantNet(new BigDecimal(net)).build();
    }

    @Test
    @DisplayName("le décompte dit, par chauffeur, ses dettes, sa part collective et l'aide aux collègues")
    void decompteParChauffeur() throws Exception {
        LigneArrete deKoffi = ligne(4, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 8, "5000");
        deKoffi.setChauffeurId(3L);
        deKoffi.setChauffeurNom("Koffi Yao");
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE, List.of(
                ligne(2, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 5, "15000"),
                collective(3, 7, "20000"), avecReste(deKoffi, "1000")));
        a.setReglements(List.of(reglement(1, "Jean Kouassi", "25000", "10000", "35000"),
                reglement(2, "Awa Traoré", "15000", "10000", "45000")));

        assertThat(texte(renderer.renderDecomptePdf(a))).containsSubsequence(
                "Collectives", "07/09/2026 Contravention 20 000 20 000 0",
                "Total des dettes 41 000 40 000 1 000",
                "4. Décompte par chauffeur",
                "Chauffeur Cotisations – Collectives – Individuelles – Autres = Versé Reste dû",
                "Jean Kouassi 60 000 10 000 15 000 0 35 000 0",
                "Awa Traoré 60 000 10 000 0 5 000 45 000 0",
                // Arrêté ancien : Awa a payé la dette de Koffi, il l'a en aide reçue.
                "Koffi Yao 0 0 6 000 -5 000 0 1 000",
                // 20 000 + 21 000 : le montant du tableau des dettes.
                "Total de l'arrêté 120 000 20 000 21 000 0 80 000 1 000");
    }

    @Test
    @DisplayName("une dette collective tient sur une ligne ; ce qu'il en reste se divise entre les chauffeurs")
    void collectivePartagee() throws Exception {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE, List.of(avecReste(collective(3, 7, "50000"), "5001")));
        a.setReglements(List.of(reglement(1, "Jean Kouassi", "10000", "10000", "0"),
                reglement(2, "Awa Traoré", "40000", "40000", "20000")));

        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).containsSubsequence(
                "07/09/2026 Contravention 55 001 50 000 5 001",
                "Total des dettes 55 001 50 000 5 001",
                "Jean Kouassi 60 000 27 500 0 -15 000 0 2 500",
                "Awa Traoré 60 000 27 501 0 15 000 20 000 2 501",
                "Total de l'arrêté 120 000 55 001 0 0 20 000 5 001",
                "l'aide reçue d'un collègue");
        assertThat(texte).doesNotContain("Équipe", "1/2");
    }

    @Test
    @DisplayName("le décompte retire les antérieures, les collectives puis les individuelles, sur une page A4")
    void decompteDansLOrdre() throws Exception {
        LigneArrete ancienneCollective = collective(3, 7, "4000");
        ancienneCollective.setDateDocument(LocalDate.of(2026, 8, 7));
        LigneArrete ancienne = ligne(2, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 5, "59000");
        ancienne.setDateDocument(LocalDate.of(2026, 8, 5));
        LigneArrete deKoffi = ligne(6, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 8, "5000");
        deKoffi.setChauffeurId(3L);
        deKoffi.setChauffeurNom("Koffi Yao");
        LigneArrete dAwa = ligne(7, TypeDocumentCreance.PENALITE, SensArrete.DEBIT, 9, "2000");
        dAwa.setChauffeurId(2L);
        dAwa.setChauffeurNom("Awa Traoré");
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE,
                List.of(ancienne, ancienneCollective, collective(4, 10, "6000"), deKoffi, dAwa));
        // Il reste 1 000 à Jean après sa vieille recette : Awa complète l'ancienne contravention.
        a.setReglements(List.of(reglement(1, "Jean Kouassi", "60000", "1000", "0"),
                reglement(2, "Awa Traoré", "16000", "9000", "44000")));

        assertThat(texte(renderer.renderDecomptePdf(a))).containsSubsequence(
                "Antérieures", "Dette collective", "Collectives", "Individuelles",
                "Cotisations – Antérieures – Collectives – Individuelles – Autres = Versé Reste dû",
                "Jean Kouassi 60 000 61 000 3 000 0 -4 000 0 0",
                "Awa Traoré 60 000 2 000 3 000 2 000 9 000 44 000 0",
                "Koffi Yao 0 0 0 5 000 -5 000 0 0",
                "Total de l'arrêté 120 000 63 000 6 000 7 000 0 44 000 0");
    }

    @Test
    @DisplayName("en mode individuel, pas de groupe collectif : la contravention sans chauffeur est individuelle")
    void contraventionsIndividuelles() throws Exception {
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE, List.of(
                ligne(2, TypeDocumentCreance.CONTRAVENTION, SensArrete.DEBIT, 5, "15000"),
                avecReste(collective(3, 7, "20000"), "1000")));
        a.setContraventionsSansChauffeur(java.util.Set.of(3L));
        a.setReglements(List.of(reglement(1, "Jean Kouassi", "25000", "10000", "35000"),
                reglement(2, "Awa Traoré", "10000", "10000", "50000")));

        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).containsSubsequence("Individuelles",
                "05/09/2026 Contravention Jean Kouassi 15 000 15 000 0",
                "07/09/2026 Contravention Sans chauffeur 21 000 20 000 1 000",
                "Total des dettes 36 000 35 000 1 000",
                "Chauffeur Cotisations – Individuelles – Autres = Versé Reste dû",
                "Jean Kouassi 60 000 15 000 10 000 35 000 0",
                "Awa Traoré 60 000 0 10 000 50 000 0",
                "Sans chauffeur 0 21 000 -20 000 0 1 000",
                "Total de l'arrêté 120 000 36 000 0 85 000 1 000");
        assertThat(texte.toLowerCase()).doesNotContain("collective");

        a.setPerimetre(PerimetreArrete.CHAUFFEUR);
        assertThat(texte(renderer.renderDecomptePdf(a))).doesNotContain("07/09/2026 Contravention");

        // Rien de réglé : zéro, pas « -0 ».
        a.setPerimetre(PerimetreArrete.VEHICULE);
        a.setLignes(List.of(avecReste(collective(3, 7, "0"), "1000")));
        assertThat(texte(renderer.renderDecomptePdf(a)))
                .contains("Sans chauffeur 0 1 000 0 0 1 000").doesNotContain("-0 ");
    }

    private static PartCollective part(long documentId, long chauffeurId, String nom, String du, String regle) {
        return PartCollective.builder().document(TypeDocumentCreance.CONTRAVENTION).documentId(documentId)
                .chauffeurId(chauffeurId).chauffeurNom(nom).du(new BigDecimal(du)).regle(new BigDecimal(regle)).build();
    }

    @Test
    @DisplayName("chacun ses dettes et sa moitié des collectives : cotisations moins dettes, sans colonne Autres")
    void chacunSesDettes() throws Exception {
        LigneArrete ancienne = ligne(2, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 5, "17000");
        ancienne.setDateDocument(LocalDate.of(2026, 8, 19));
        LigneArrete dAwa = ligne(5, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 23, "1000");
        dAwa.setChauffeurId(2L);
        dAwa.setChauffeurNom("Awa Traoré");
        ArreteCompte a = arrete(PerimetreArrete.VEHICULE, List.of(
                ancienne, avecReste(collective(3, 7, "20330"), "14670"), dAwa,
                avecReste(ligne(6, TypeDocumentCreance.RECETTE, SensArrete.DEBIT, 24, "0"), "43000")));
        ReglementArrete jean = reglement(1, "Jean Kouassi", "19830", "2830", "0");
        jean.setTotalCotisations(new BigDecimal("19830"));
        jean.setReliquatReporte(new BigDecimal("43000"));
        ReglementArrete awa = reglement(2, "Awa Traoré", "18500", "17500", "270");
        awa.setTotalCotisations(new BigDecimal("18770"));
        a.setReglements(List.of(jean, awa));
        a.setPartsCollectives(List.of(part(3, 1, "Jean Kouassi", "17500", "2830"),
                part(3, 2, "Awa Traoré", "17500", "17500")));

        String texte = texte(renderer.renderDecomptePdf(a));
        assertThat(texte).containsSubsequence("Total des dettes 96 000 38 330 57 670",
                "Cotisations – Antérieures – Collectives – Individuelles = Versé Reste dû",
                "Jean Kouassi 19 830 17 000 17 500 43 000 0 57 670",
                "Awa Traoré 18 770 0 17 500 1 000 270 0",
                "Total de l'arrêté 38 600 17 000 35 000 44 000 270 57 670");
        assertThat(texte).doesNotContain("Autres", "collègue", "Équipe");
    }

    @Test
    @DisplayName("sur un arrêté par chauffeur, les dettes collectives sont rappelées hors total, même anciennes")
    void dettesCollectivesRappeleesAuChauffeur() throws Exception {
        ArreteCompte a = arrete(PerimetreArrete.CHAUFFEUR, List.of());
        a.setDettesRestantes(List.of(DetteRestanteArrete.builder()
                .document(TypeDocumentCreance.CONTRAVENTION).documentId(10L).immatriculation("1234 AB 01")
                .dateDocument(LocalDate.of(2026, 7, 25)).reste(new BigDecimal("3000")).build()));

        assertThat(texte(renderer.renderDecomptePdf(a))).containsSubsequence(
                "Antérieures", "Aucune", "Collectives",
                "25/07/2026 Contravention 1234 AB 01 3 000 0 3 000",
                "Total des dettes du chauffeur 0 0 0",
                "elles ne sont pas déduites ici");
    }
}
