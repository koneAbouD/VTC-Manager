import 'package:flutter_test/flutter_test.dart';

import 'package:vtc_manager/core/utils/recu_paiement.dart';
import 'package:vtc_manager/features/recu/data/models/recu_ecritures_model.dart';

/// Le reçu est ce que le chauffeur garde du versement : il doit dire d'emblée
/// ce qui a été reçu, pour quoi, et ce qui reste — sans jamais afficher un champ
/// vide, qui ferait douter du reste.
void main() {
  RecuPaiement recu({
    String? chauffeur = 'Jean Kouassi',
    String? vehicule = '1234 AB 01',
    List<LigneRecu>? lignes,
    String? mode = 'Espèces',
    String? reference,
    double? resteDu,
    double? detteTotale,
    List<DetteRecu> dettes = const [],
    bool journeeAVenir = false,
    bool? auVolant = true,
  }) =>
      RecuPaiement(
        chauffeur: chauffeur,
        vehicule: vehicule,
        lignes: lignes ??
            const [LigneRecu(libelle: 'Recette du 10/09/2026', montant: 15000)],
        modePaiement: mode,
        date: DateTime(2026, 9, 11),
        reference: reference,
        resteDu: resteDu,
        detteTotale: detteTotale,
        dettes: dettes,
        journeeAVenir: journeeAVenir,
        auVolant: auVolant,
      );

  test('le montant reçu vient en premier, en gras, avec le jour et le mode', () {
    final texte = composerRecu(recu());

    expect(texte, startsWith('✅ *Paiement reçu — TMK*'));
    expect(texte, contains('Bonjour Jean,'));
    expect(texte,
        contains('nous avons bien reçu *${montantRecu(15000)}* le 11/09/2026 en espèces.'));
    expect(texte, contains('✅ Recette du 10/09/2026'));
    expect(texte, endsWith('Merci et bonne route !'));
  });

  test('les montants sont en FCFA, la monnaie des billets', () {
    expect(montantRecu(15000), endsWith(' FCFA'));
    expect(composerRecu(recu()), isNot(contains('XOF')));
  });

  test('plusieurs créances soldées sont détaillées, montant par montant', () {
    final texte = composerRecu(recu(lignes: const [
      LigneRecu(libelle: 'Recette du 10/09/2026', montant: 15000),
      LigneRecu(libelle: 'Cotisation carburant du 10/09/2026', montant: 2000),
    ]));

    expect(texte, contains('*${montantRecu(17000)}* le 11/09/2026 en espèces :'));
    expect(texte, contains('✅ Recette du 10/09/2026 : ${montantRecu(15000)}'));
    expect(texte,
        contains('✅ Cotisation carburant du 10/09/2026 : ${montantRecu(2000)}'));
  });

  test('Mobile Money se lit dans la phrase', () {
    expect(composerRecu(recu(mode: 'Mobile Money')), contains('par Mobile Money'));
  });

  test('sans aucune dette, le chauffeur est à jour', () {
    final texte = composerRecu(recu(resteDu: 0, detteTotale: 0));
    expect(texte, contains('Vous êtes à jour.'));
    expect(texte, isNot(contains('Reste à payer')));
  });

  // Solder une journée ne solde pas les autres : la recette d'avant-hier ou
  // une cotisation impayée restent dues.
  test('une journée soldée n\'efface pas les autres créances', () {
    final texte = composerRecu(recu(resteDu: 0, detteTotale: 12000));
    expect(texte, isNot(contains('à jour')));
    expect(texte, isNot(contains('Reste à payer')));
    expect(texte,
        contains('\n\n📌 *Il vous reste à payer : ${montantRecu(12000)}*\n\n'));
  });

  test('reste du jour et total des créances se disent séparément', () {
    final texte = composerRecu(recu(resteDu: 1500, detteTotale: 12000));
    expect(texte,
        contains('Reste à payer (recette et cotisation du jour) : *${montantRecu(1500)}*'));
    expect(texte,
        contains('📌 *Il vous reste à payer : ${montantRecu(12000)}*'));
  });

  group('détail des dettes', () {
    DetteRecu dette(NatureDette nature, int jour, double reste) => DetteRecu(
        nature: nature, journee: DateTime(2026, 9, jour), reste: reste);

    test('par nature, de la plus ancienne à la plus récente, sous-totaux dits',
        () {
      final texte = composerRecu(recu(resteDu: 1500, detteTotale: 13500, dettes: [
        dette(NatureDette.penalite, 7, 2000),
        dette(NatureDette.cotisation, 10, 1500),
        dette(NatureDette.recette, 8, 6000),
        dette(NatureDette.recette, 5, 4000),
      ]));

      expect(
          texte,
          contains('📌 *Il vous reste à payer : ${montantRecu(13500)}*\n\n'
              '*Recettes : ${montantRecu(10000)}*\n'
              '❌ sam. 05/09/2026 : ${montantRecu(4000)}\n'
              '❌ mar. 08/09/2026 : ${montantRecu(6000)}\n\n'
              '*Cotisations : ${montantRecu(1500)}*\n'
              '❌ jeu. 10/09/2026 : ${montantRecu(1500)}\n\n'
              '*Pénalités : ${montantRecu(2000)}*\n'
              '❌ lun. 07/09/2026 : ${montantRecu(2000)}\n\n'));
      // Le reste du jour est déjà dans le détail.
      expect(texte, isNot(contains('cotisation du jour')));
    });

    test('les journées en trop se résument, sans rien perdre du total', () {
      final texte = composerRecu(recu(detteTotale: 8000, dettes: [
        for (var j = 1; j <= 8; j++) dette(NatureDette.cotisation, j, 1000),
      ]));
      expect('❌ '.allMatches(texte), hasLength(6));
      expect(texte, contains('*Cotisations : ${montantRecu(8000)}*'));
      expect(texte, contains('❌ 3 autres plus récentes : ${montantRecu(3000)}'));
    });

    test('une journée payée d\'avance garde son reste à part', () {
      final texte = composerRecu(recu(
          resteDu: 500,
          journeeAVenir: true,
          detteTotale: 4000,
          dettes: [dette(NatureDette.recette, 5, 4000)]));
      expect(texte, contains('cotisation du jour) : *${montantRecu(500)}*'));
    });

    test('lu du serveur ; illisible, il laisse le total seul', () {
      Map<String, dynamic> json(String document) => {
            'chauffeurNom': 'Jean Kouassi',
            'lignes': [
              {'libelle': 'Recette', 'journee': '2026-09-10', 'montant': 15000}
            ],
            'detteChauffeur': 4000,
            'creances': [
              {'document': document, 'journee': '2026-09-05', 'restant': 4000}
            ],
          };
      final lu = recuEcrituresFromJson(json('COTISATION')).recu;
      expect(lu.dettes.single.nature, NatureDette.cotisation);
      expect(lu.dettes.single.reste, 4000);
      expect(lu.journeeAVenir, isFalse);

      final inconnu = recuEcrituresFromJson(json('AUTRE')).recu;
      expect(inconnu.dettes, isEmpty);
      expect(composerRecu(inconnu), contains('reste à payer : ${montantRecu(4000)}'));
    });
  });

  test('aucune créance mais la cotisation du jour reste due : pas « à jour »',
      () {
    final texte = composerRecu(recu(resteDu: 500, detteTotale: 0));
    expect(texte, isNot(contains('à jour')));
    expect(texte, contains('Aucune autre créance en cours.'));
  });

  test('dette inconnue : un solde nul sur ces créances ne dit pas « à jour »',
      () {
    final texte = composerRecu(recu(resteDu: 0));
    expect(texte, isNot(contains('à jour')));
    expect(texte, isNot(contains('Reste à payer')));
  });

  test('un reste dû est annoncé en gras', () {
    expect(composerRecu(recu(resteDu: 5000)),
        contains('Reste à payer (recette et cotisation du jour) : '
            '*${montantRecu(5000)}*'));
  });

  // Une recette au réel n'a pas de dû d'avance : le reçu doit alors se taire
  // plutôt qu'annoncer un solde faux.
  test('un dû inconnu ne fait apparaître aucun solde', () {
    final texte = composerRecu(recu());
    expect(texte, isNot(contains('Reste à payer')));
    expect(texte, isNot(contains('à jour')));
  });

  test('les champs absents ne laissent ni libellé vide ni bloc vide', () {
    final texte = composerRecu(recu(chauffeur: null, vehicule: null, mode: null));

    expect(texte, contains('Bonjour,'));
    expect(texte, contains('nous avons bien reçu *${montantRecu(15000)}* le 11/09/2026.'));
    expect(texte, isNot(contains('Véhicule')));
    expect(texte, isNot(contains('Réf.')));
    expect(texte, isNot(contains('null')));
    expect(texte, isNot(contains('\n\n\n')));
  });

  test('véhicule et référence tiennent sur une ligne', () {
    expect(composerRecu(recu(reference: 'MP260911.1523.A1234')),
        contains('Véhicule 1234 AB 01 · Réf. MP260911.1523.A1234'));
  });

  test('au volant aujourd\'hui : bonne route ; de repos : bon repos', () {
    expect(composerRecu(recu(auVolant: true)), endsWith('Merci et bonne route !'));
    expect(composerRecu(recu(auVolant: false)), endsWith('Merci et bon repos !'));
  });

  test('hors service ou inconnu : un merci seul, ni route ni repos', () {
    final texte = composerRecu(recu(auVolant: null));
    expect(texte, endsWith('Merci !'));
    expect(texte, isNot(contains('route')));
    expect(texte, isNot(contains('repos')));
  });

  test('joint au PDF, le message le signale ; seul, il n\'en dit rien', () {
    expect(composerRecu(recu(), avecPieceJointe: true),
        contains('📎 Le reçu détaillé vous est envoyé en PDF.'));
    expect(composerRecu(recu()), isNot(contains('PDF')));
  });
}
