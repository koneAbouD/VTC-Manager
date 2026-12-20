import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:intl/date_symbol_data_local.dart';

import 'package:vtc_manager/core/utils/currency_formatter.dart';
import 'package:vtc_manager/features/condition_travail/presentation/pages/condition_travail_models.dart';
import 'package:vtc_manager/features/condition_travail/presentation/pages/condition_travail_wizard_page.dart';
import 'package:vtc_manager/features/tresorerie/data/datasources/tresorerie_remote_datasource.dart';
import 'package:vtc_manager/features/tresorerie/domain/entities/compte_courant.dart';
import 'package:vtc_manager/features/tresorerie/presentation/pages/arrete_form_page.dart';
import 'package:vtc_manager/features/tresorerie/presentation/providers/tresorerie_providers.dart';

/// Ne sert que l'aperçu : c'est tout ce que l'écran lit à l'ouverture.
class _Source implements TresorerieRemoteDatasource {
  final ArreteCompte apercu;
  _Source(this.apercu);

  @override
  dynamic noSuchMethod(Invocation i) => i.memberName == #getApercuArrete
      ? Future<ArreteCompte>.value(apercu)
      : super.noSuchMethod(i);
}

LigneArrete _cotisation(int id, int chauffeur, double montant) => LigneArrete(
    document: 'COTISATION',
    documentId: id,
    chauffeurId: chauffeur,
    montant: montant,
    sens: 'CREDIT');

ReglementArrete _reglement(int id, String nom) => ReglementArrete(
    chauffeurId: id,
    chauffeurNom: nom,
    totalCotisations: 0,
    totalCreancesCompensees: 0,
    montantNet: 0,
    reliquatReporte: 0);

Future<void> _ouvrir(WidgetTester tester, Widget page,
    [ArreteCompte? apercu]) async {
  tester.view.physicalSize = const Size(1200, 6000);
  tester.view.devicePixelRatio = 2;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(ProviderScope(
    overrides: [
      if (apercu != null)
        tresorerieDatasourceProvider.overrideWithValue(_Source(apercu)),
    ],
    child: MaterialApp(home: page),
  ));
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(() async => initializeDateFormatting('fr_FR', null));

  testWidgets('la restitution partage la dette collective entre les chauffeurs',
      (tester) async {
    await _ouvrir(
      tester,
      const ArreteFormPage(
          perimetre: 'VEHICULE', perimetreId: 4, libelle: '1234 AB 01'),
      ArreteCompte(
        perimetre: 'VEHICULE',
        perimetreId: 4,
        periodeDebut: DateTime(2026, 8, 1),
        periodeFin: DateTime(2026, 8, 31),
        totalRestitue: 0,
        lignes: [
          _cotisation(1, 3, 10000),
          _cotisation(2, 9, 1000),
          const LigneArrete(
              document: 'CONTRAVENTION',
              documentId: 900,
              montant: 6000,
              restant: 6000,
              montantDu: 6000,
              sens: 'DEBIT'),
        ],
        reglements: [_reglement(3, 'Aya Traoré'), _reglement(9, 'Koffi Yao')],
      ),
    );

    expect(find.text('Dettes collectives'), findsOneWidget);
    // 3 000 chacun. Koffi n'a que 1 000 : Aya complète, et l'écran le dit.
    expect(find.text('Part de Aya Traoré'), findsOneWidget);
    expect(find.text('Part de Koffi Yao'), findsOneWidget);
    expect(
        find.text('dont ${CurrencyFormatter.format(3000)} '
            'pour sa part des dettes collectives'),
        findsNWidgets(2));
    expect(
        find.text('${CurrencyFormatter.format(2000)} de cette part payés par '
            'un collègue'),
        findsOneWidget);
    expect(
        find.text('dont ${CurrencyFormatter.format(2000)} pour les dettes '
            'd\'autres chauffeurs du véhicule'),
        findsOneWidget);
    expect(
        find.text('Verser ${CurrencyFormatter.format(5000)}'), findsOneWidget);
  });

  testWidgets('antérieures, puis collectives, puis individuelles',
      (tester) async {
    LigneArrete dette(int id, DateTime date, double montant,
            {int? chauffeur}) =>
        LigneArrete(
            document: chauffeur == null ? 'CONTRAVENTION' : 'RECETTE',
            documentId: id,
            chauffeurId: chauffeur,
            dateDocument: date,
            montant: 0,
            restant: montant,
            montantDu: montant,
            sens: 'DEBIT');
    await _ouvrir(
      tester,
      const ArreteFormPage(
          perimetre: 'VEHICULE', perimetreId: 4, libelle: '1234 AB 01'),
      ArreteCompte(
        perimetre: 'VEHICULE',
        perimetreId: 4,
        periodeDebut: DateTime(2026, 8, 1),
        periodeFin: DateTime(2026, 8, 31),
        totalRestitue: 0,
        lignes: [
          LigneArrete(
              document: 'COTISATION',
              documentId: 1,
              chauffeurId: 3,
              dateDocument: DateTime(2026, 8, 4),
              montant: 10000,
              sens: 'CREDIT'),
          dette(100, DateTime(2026, 7, 20), 7000, chauffeur: 3),
          dette(200, DateTime(2026, 8, 2), 5000, chauffeur: 3),
          dette(900, DateTime(2026, 8, 6), 4000),
        ],
        reglements: [_reglement(3, 'Aya Traoré')],
      ),
    );

    // 10 000 − 7 000 de juillet : la contravention passe avant la recette du mois.
    expect(
        find.text('dont ${CurrencyFormatter.format(3000)} '
            'pour sa part des dettes collectives'),
        findsOneWidget);
  });

  testWidgets('la restitution par chauffeur rappelle les dettes collectives',
      (tester) async {
    await _ouvrir(
      tester,
      const ArreteFormPage(
          perimetre: 'CHAUFFEUR', perimetreId: 3, libelle: 'Aya Traoré'),
      ArreteCompte(
        perimetre: 'CHAUFFEUR',
        perimetreId: 3,
        periodeDebut: DateTime(2026, 8, 1),
        periodeFin: DateTime(2026, 8, 31),
        totalRestitue: 0,
        lignes: [_cotisation(1, 3, 10000)],
        reglements: [_reglement(3, 'Aya Traoré')],
        dettesRestantes: const [
          DetteRestanteArrete(
              document: 'CONTRAVENTION', documentId: 900, reste: 6000),
        ],
      ),
    );

    expect(find.textContaining('Dettes collectives non réglées'),
        findsOneWidget);
    expect(
        find.text('Verser ${CurrencyFormatter.format(10000)}'), findsOneWidget);
  });

  group('condition de travail', () {
    ConditionTravailLocal condition(Map<String, dynamic> champs) =>
        ConditionTravailLocal.fromJson(
            {'id': 1, 'nom': 'Jour', 'nbChauffeurs': 2, ...champs});

    test('collective par défaut, individuelle si le serveur le dit', () {
      expect(condition({}).contraventionsCollectives, isTrue);
      final individuelle = condition({'contraventionsCollectives': false});
      expect(individuelle.contraventionsCollectives, isFalse);
      expect(individuelle.toJson()['contraventionsCollectives'], isFalse);
    });

    testWidgets('l\'interrupteur bascule, et disparaît avec un seul chauffeur',
        (tester) async {
      await _ouvrir(
          tester, ConditionTravailWizardPage(initialCondition: condition({})));

      final interrupteur = find.byKey(const Key('contraventions_collectives'));
      expect(tester.widget<Switch>(interrupteur).value, isTrue);
      await tester.tap(interrupteur);
      await tester.pumpAndSettle();
      expect(tester.widget<Switch>(interrupteur).value, isFalse);

      await tester.tap(find.text('1 chauffeur'));
      await tester.pumpAndSettle();
      expect(interrupteur, findsNothing);
    });
  });
}
