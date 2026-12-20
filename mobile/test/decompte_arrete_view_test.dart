import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:intl/date_symbol_data_local.dart';

import 'package:vtc_manager/features/tresorerie/domain/entities/compte_courant.dart';
import 'package:vtc_manager/features/tresorerie/domain/entities/decompte_arrete.dart';
import 'package:vtc_manager/features/tresorerie/presentation/widgets/decompte_arrete_view.dart';

/// Un arrêté ancien, sans le détail des parts : Aya complète la part de Koffi, une
/// dette de juillet, une contravention sans conducteur, une recette annulée.
ArreteCompte arreteExemple() {
  Map<String, dynamic> ligne(String doc, int id, int? chauffeur, String date,
          double montant, {double? reste}) =>
      {
        'document': doc,
        'documentId': id,
        'chauffeurId': chauffeur,
        'chauffeurNom': switch (chauffeur) {
          3 => 'Traoré Aya',
          9 => 'Yao Koffi',
          _ => null
        },
        'dateDocument': date,
        'montant': montant,
        'resteApres': reste,
        'sens': doc == 'COTISATION' ? 'CREDIT' : 'DEBIT',
      };
  return ArreteCompte.fromJson({
    'id': 12,
    'perimetre': 'VEHICULE',
    'perimetreId': 4,
    'periodeDebut': '2026-08-04',
    'periodeFin': '2026-08-27',
    'lignes': [
      ligne('COTISATION', 1, 3, '2026-08-04', 20000),
      ligne('COTISATION', 2, 9, '2026-08-05', 3000),
      ligne('RECETTE', 100, 3, '2026-07-20', 5000, reste: 0),
      ligne('CONTRAVENTION', 900, null, '2026-08-06', 10000, reste: 0),
      ligne('RECETTE', 200, 3, '2026-08-10', 4000, reste: 0),
    ],
    'reglements': [
      {
        'chauffeurId': 3,
        'chauffeurNom': 'Traoré Aya',
        'totalCotisations': 20000,
        'totalCreancesCompensees': 16000,
        'partDettesCollectives': 7000,
        'montantNet': 4000,
        'reliquatReporte': 0,
      },
      {
        'chauffeurId': 9,
        'chauffeurNom': 'Yao Koffi',
        'totalCotisations': 3000,
        'totalCreancesCompensees': 3000,
        'partDettesCollectives': 3000,
        'montantNet': 0,
        'reliquatReporte': 6000,
      },
    ],
    'dettesRestantes': [
      {
        'document': 'RECETTE',
        'documentId': 201,
        'chauffeurId': 9,
        'chauffeurNom': 'Yao Koffi',
        'dateDocument': '2026-08-12',
        'reste': 6000,
      },
      {
        'document': 'CONTRAVENTION',
        'documentId': 901,
        'chauffeurId': null,
        'dateDocument': '2026-08-15',
        'reste': 2000,
      },
    ],
    'precedentDebut': '2026-07-01',
    'precedentFin': '2026-07-31',
    'contraventionsSansChauffeur': [901],
    'recettesAnnulees': [
      {
        'date': '2026-08-20',
        'chauffeurNom': 'Yao Koffi',
        'montant': 15000,
        'motif': 'Véhicule au garage',
      },
    ],
  });
}

void main() {
  setUpAll(() async => initializeDateFormatting('fr_FR', null));

  test('les parts et les groupes sont ceux du PDF', () {
    final d = DecompteArrete.de(arreteExemple());

    expect(d.anterieures.map((x) => x.documentId), [100]);
    expect(d.collectives.map((x) => x.documentId), [900]);
    expect(d.individuelles.map((x) => x.documentId), [200, 201, 901]);
    expect([
      for (final p in d.parts)
        [p.cotisations, p.anterieures, p.collectives, p.individuelles, p.autres,
          p.verse, p.reste]
    ], [
      [20000, 5000, 5000, 4000, 2000, 4000, 0],
      [3000, 0, 5000, 6000, -2000, 0, 6000],
      // La contravention sans conducteur.
      [0, 0, 0, 2000, 0, 0, 2000],
    ]);
    // Le reste dû des deux tableaux retombe sur le même total.
    expect(d.dettesComptees.fold(0.0, (s, x) => s + x.reste), 8000);
  });

  test('une dette réglée par un collègue se lit chez celui qui la devait', () {
    LigneArrete ligne(String doc, int id, int chauffeur, double montant) =>
        LigneArrete(
            document: doc,
            documentId: id,
            chauffeurId: chauffeur,
            montant: montant,
            sens: doc == 'COTISATION' ? 'CREDIT' : 'DEBIT');
    final d = DecompteArrete.de(ArreteCompte(
      perimetre: 'VEHICULE',
      perimetreId: 4,
      periodeDebut: DateTime(2026, 8, 1),
      periodeFin: DateTime(2026, 8, 31),
      totalRestitue: 20000,
      lignes: [
        ligne('COTISATION', 1, 3, 100000),
        ligne('RECETTE', 7, 3, 30000),
        ligne('RECETTE', 8, 9, 50000),
      ],
      reglements: const [
        ReglementArrete(
            chauffeurId: 3,
            totalCotisations: 100000,
            totalCreancesCompensees: 80000,
            partDettesCollectives: 0,
            montantNet: 20000,
            reliquatReporte: 0),
      ],
    ));

    expect([for (final p in d.parts) [p.individuelles, p.autres, p.verse]], [
      [30000, 50000, 20000],
      [50000, -50000, 0],
    ]);
  });

  test('chacun ses dettes et sa moitié des collectives', () {
    LigneArrete ligne(String doc, int id, int? chauffeur, double montant,
            [double reste = 0]) =>
        LigneArrete(
            document: doc,
            documentId: id,
            chauffeurId: chauffeur,
            montant: montant,
            resteApres: reste,
            sens: doc == 'COTISATION' ? 'CREDIT' : 'DEBIT');
    PartCollective part(int chauffeur, double regle) => PartCollective(
        document: 'CONTRAVENTION',
        documentId: 900,
        chauffeurId: chauffeur,
        du: 17500,
        duFerme: 17500,
        regle: regle);
    final arrete = ArreteCompte(
      perimetre: 'VEHICULE',
      perimetreId: 4,
      periodeDebut: DateTime(2026, 11, 1),
      periodeFin: DateTime(2026, 11, 30),
      totalRestitue: 270,
      lignes: [
        ligne('COTISATION', 1, 3, 19830),
        ligne('COTISATION', 2, 9, 18770),
        ligne('RECETTE', 10, 3, 17000, 43000),
        ligne('CONTRAVENTION', 900, null, 20330, 14670),
        ligne('RECETTE', 11, 9, 1000),
      ],
      reglements: const [
        ReglementArrete(
            chauffeurId: 3,
            totalCotisations: 19830,
            totalCreancesCompensees: 19830,
            partDettesCollectives: 2830,
            montantNet: 0,
            reliquatReporte: 43000),
        ReglementArrete(
            chauffeurId: 9,
            totalCotisations: 18770,
            totalCreancesCompensees: 18500,
            partDettesCollectives: 17500,
            montantNet: 270,
            reliquatReporte: 0),
      ],
      partsCollectives: [part(3, 2830), part(9, 17500)],
    );

    expect([
      for (final p in DecompteArrete.de(arrete).parts)
        [p.cotisations, p.collectives, p.individuelles, p.autres, p.verse, p.reste]
    ], [
      [19830, 17500, 60000, 0, 0, 57670],
      [18770, 17500, 1000, 0, 270, 0],
    ]);
    // Le message WhatsApp reprend les mêmes montants.
    final r = arrete.repartition(arrete.reglements.first);
    expect([r.sesDettes, r.partCollective, r.autres, r.resteCollectif],
        [17000, 2830, 0, 14670]);
  });

  testWidgets('les quatre sections du PDF tiennent sur un téléphone',
      (tester) async {
    tester.view.physicalSize = const Size(360, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(
            body: SingleChildScrollView(
                child: DecompteArreteView(arrete: arreteExemple())))));

    for (final titre in [
      '1. Cotisations versées',
      '2. Dettes',
      '3. Recettes annulées',
      '4. Décompte par chauffeur',
      'Antérieures : arrêté du 01/07/2026 au 31/07/2026',
      'Motif : Véhicule au garage',
      '15/08/2026\nSans chauffeur',
      'Total des cotisations (2 versements)',
    ]) {
      expect(find.text(titre), findsOneWidget, reason: titre);
    }
    // Août entier, moins les deux jours versés.
    expect(find.text('Pas de cotisation versée ce jour'), findsNWidgets(29));
    // Une coche par cotisation versée, une croix par jour vide, sur une ligne.
    expect(find.byIcon(Icons.check_circle), findsNWidgets(2));
    expect(find.byIcon(Icons.cancel), findsNWidgets(29));
    for (final e
        in find.text('Pas de cotisation versée ce jour').evaluate().take(1)) {
      expect(e.size!.height, lessThan(20));
    }
    expect(find.byType(Checkbox), findsNothing);
    expect(find.text('-0'), findsNothing);
    // Le total de l'arrêté se lit sans faire défiler le tableau.
    expect(tester.getRect(find.text('Total de l\'arrêté')).right,
        lessThanOrEqualTo(360));
    expect(tester.takeException(), isNull);
  });
}
