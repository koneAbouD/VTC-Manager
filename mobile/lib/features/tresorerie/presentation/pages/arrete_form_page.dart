import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/theme/app_colors.dart';
import '../../../../core/utils/bytes_downloader.dart';
import '../../../../core/utils/currency_formatter.dart';
import '../../../../core/widgets/app_header.dart';
import '../../../../core/widgets/month_filter_pill.dart';
import '../../domain/entities/compte_courant.dart';
import '../providers/tresorerie_providers.dart';
import '../widgets/decompte_arrete_view.dart';

/// Formulaire d'arrêté de compte : **sélectionner les lignes** à restituer et
/// les créances à compenser, prévisualiser le décompte (fonds − créances = net),
/// puis confirmer. Toutes les lignes sont cochées par défaut → l'arrêté total
/// reste le comportement d'un simple « Restituer ».
///
/// L'écran s'ouvre sur **tout le fonds détenu**, pas sur le mois courant : c'est
/// le solde que la liste des comptes courants vient d'annoncer, et l'utilisateur
/// qui tape dessus s'attend à le retrouver. Restreindre à un mois reste possible,
/// mais c'est un geste explicite.
class ArreteFormPage extends ConsumerStatefulWidget {
  final String perimetre; // CHAUFFEUR | VEHICULE
  final int perimetreId;
  final String libelle;

  const ArreteFormPage({
    super.key,
    required this.perimetre,
    required this.perimetreId,
    required this.libelle,
  });

  @override
  ConsumerState<ArreteFormPage> createState() => _ArreteFormPageState();
}

class _ArreteFormPageState extends ConsumerState<ArreteFormPage> {
  /// Mois choisi, ou null pour « tout le fonds détenu » (l'état par défaut).
  int? _annee;
  int? _mois;
  String _mode = 'ESPECES';

  ArreteCompte? _apercu;
  bool _loading = true;
  bool _submitting = false;
  bool _telechargement = false;
  String? _erreur;

  /// Cotisations retenues (documentId de la ligne de cotisation).
  final Set<int> _cotisationsChoisies = {};

  /// Créances retenues, clé « DOCUMENT:documentId ».
  final Set<String> _creancesChoisies = {};

  static String _cleCreance(LigneArrete l) => '${l.document}:${l.documentId}';

  @override
  void initState() {
    super.initState();
    _chargerApercu();
  }

  bool get _toutLeFonds => _mois == null || _annee == null;

  /// Bornes envoyées au serveur. Sans mois choisi, on ouvre large des deux
  /// côtés : le serveur resserre ensuite la période enregistrée sur les
  /// cotisations réellement restituées, l'historique reste donc lisible.
  ///
  /// La borne haute va au-delà d'aujourd'hui à dessein : la liste des comptes
  /// courants ne borne rien, et s'arrêter à la date du jour ferait manquer à cet
  /// écran une cotisation générée d'avance — le solde annoncé sur la ligne
  /// qu'on vient de taper ne s'y retrouverait plus.
  DateTime get _debut =>
      _toutLeFonds ? DateTime(2000, 1, 1) : DateTime(_annee!, _mois!, 1);
  DateTime get _fin =>
      _toutLeFonds ? DateTime(2100, 12, 31) : DateTime(_annee!, _mois! + 1, 0);

  Future<void> _chargerApercu() async {
    setState(() {
      _loading = true;
      _erreur = null;
    });
    try {
      final apercu = await ref.read(tresorerieDatasourceProvider).getApercuArrete(
            perimetre: widget.perimetre,
            perimetreId: widget.perimetreId,
            debut: _debut,
            fin: _fin,
          );
      if (mounted) {
        setState(() {
          _apercu = apercu;
          _toutSelectionner(apercu);
        });
      }
    } catch (e) {
      if (mounted) setState(() => _erreur = '$e');
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  void _toutSelectionner(ArreteCompte apercu) {
    _cotisationsChoisies
      ..clear()
      ..addAll(apercu.lignes.where((l) => l.estCredit).map((l) => l.documentId));
    _creancesChoisies
      ..clear()
      ..addAll(apercu.lignes.where((l) => !l.estCredit).map(_cleCreance));
  }

  void _toutCocher() {
    final apercu = _apercu;
    if (apercu != null) setState(() => _toutSelectionner(apercu));
  }

  void _toutDecocher() => setState(() {
        _cotisationsChoisies.clear();
        _creancesChoisies.clear();
      });

  // ── Décompte local (le serveur reste l'autorité) ────────────────────────────

  bool _cotChoisie(LigneArrete l) => _cotisationsChoisies.contains(l.documentId);
  bool _creChoisie(LigneArrete l) => _creancesChoisies.contains(_cleCreance(l));

  /// La plus ancienne dette d'abord ; l'identifiant départage deux documents du
  /// même jour, pour que l'écran impute dans le même ordre que le serveur.
  static int _parAnteriorite(LigneArrete a, LigneArrete b) {
    final da = a.dateDocument;
    final db = b.dateDocument;
    if (da == null && db == null) return a.documentId.compareTo(b.documentId);
    if (da == null) return 1;
    if (db == null) return -1;
    final parJour = da.compareTo(db);
    return parJour != 0 ? parJour : a.documentId.compareTo(b.documentId);
  }

  /// Dernier jour du dernier mois de cotisations cochées : la fin de l'arrêté,
  /// telle que le serveur la calcule.
  DateTime get _finDuFonds {
    final dates = [
      for (final l in _apercu!.lignes)
        if (l.estCredit && _cotChoisie(l)) l.dateDocument
    ].nonNulls;
    if (dates.isEmpty) return _fin;
    final derniere = dates.reduce((a, b) => a.isAfter(b) ? a : b);
    return DateTime(derniere.year, derniere.month + 1, 0);
  }

  static bool _posterieure(LigneArrete l, DateTime fin) =>
      !l.estCredit && (l.dateDocument?.isAfter(fin) ?? false);

  /// Premier jour du premier mois de cotisations cochées. Le mois choisi ne
  /// suffit pas : sur « tout le fonds », aucune dette ne serait antérieure.
  DateTime get _debutDuFonds {
    final dates = [
      for (final l in _apercu!.lignes)
        if (l.estCredit && _cotChoisie(l)) l.dateDocument
    ].nonNulls;
    if (dates.isEmpty) return _debut;
    final premiere = dates.reduce((a, b) => a.isBefore(b) ? a : b);
    return DateTime(premiere.year, premiere.month, 1);
  }

  /// L'arrêté que donnerait la sélection, recalculé localement pour que cocher
  /// une case réponde tout de suite. Le serveur reste l'autorité : ce calcul ne
  /// décide de rien, il annonce.
  ///
  /// Même ordre que lui : les dettes antérieures au premier mois de cotisations
  /// retenu, puis les dettes collectives, puis les individuelles. Les collectives
  /// — sur un arrêté par véhicule seulement — se partagent à parts égales, et ce
  /// qui reste à la fin passe aux dettes des autres chauffeurs du véhicule.
  /// Reproduire un simple min(fonds, créances) par chauffeur afficherait un net
  /// que l'arrêté ne verserait pas.
  ArreteCompte _calculer(ArreteCompte apercu) {
    final parVehicule = widget.perimetre == 'VEHICULE';
    final debut = _debutDuFonds;
    final fin = _finDuFonds;
    final cotisations =
        apercu.lignes.where((l) => l.estCredit && _cotChoisie(l)).toList();
    final dettes = apercu.lignes
        .where((l) => !l.estCredit && !_posterieure(l, fin))
        .toList();
    final reste = {for (final l in dettes) _cleCreance(l): l.du};

    final fonds = <int, double>{
      for (final l in apercu.lignes)
        if (l.chauffeurId != null) l.chauffeurId!: 0
    };
    for (final l in cotisations) {
      fonds[l.chauffeurId!] = fonds[l.chauffeurId!]! + l.montant;
    }
    final dispo = {...fonds};
    final collectif = {for (final id in fonds.keys) id: 0.0};

    void imputer(int id, Iterable<LigneArrete> creances) {
      for (final l in creances) {
        if (dispo[id]! <= 0) return;
        if (!_creChoisie(l)) continue;
        final cle = _cleCreance(l);
        final part = math.min(dispo[id]!, reste[cle]!);
        dispo[id] = dispo[id]! - part;
        reste[cle] = reste[cle]! - part;
      }
    }

    // Parts égales entre les fonds disponibles, servis du plus petit au plus
    // grand : ce que l'un ne peut pas couvrir passe aux suivants. Arrondi au
    // franc, le dernier prenant le reste — comme le serveur.
    void partager(LigneArrete l) {
      final cle = _cleCreance(l);
      final ids = [
        for (final e in dispo.entries)
          if (e.value > 0) e.key
      ]..sort((a, b) {
          final parFonds = dispo[a]!.compareTo(dispo[b]!);
          return parFonds != 0 ? parFonds : a.compareTo(b);
        });
      for (final (i, id) in ids.indexed) {
        final du = reste[cle]!;
        final restants = ids.length - i;
        final part = math.min(
            dispo[id]!, restants == 1 ? du : (du / restants).floorToDouble());
        dispo[id] = dispo[id]! - part;
        collectif[id] = collectif[id]! + part;
        reste[cle] = du - part;
      }
    }

    bool anterieure(LigneArrete l) => l.dateDocument?.isBefore(debut) ?? false;
    Iterable<LigneArrete> cellesDe(int id) =>
        dettes.where((l) => l.chauffeurId == id);
    final collectives = [
      if (parVehicule)
        for (final l in dettes)
          if (l.estCollective && _creChoisie(l)) l
    ]..sort(_parAnteriorite);

    for (final id in fonds.keys) {
      imputer(id, cellesDe(id).where(anterieure));
    }
    collectives.where(anterieure).forEach(partager);
    collectives.where((l) => !anterieure(l)).forEach(partager);
    for (final id in fonds.keys) {
      imputer(id, cellesDe(id));
    }
    if (parVehicule) {
      final desChauffeurs = dettes.where((l) => !l.estCollective).toList()
        ..sort(_parAnteriorite);
      for (final id in fonds.keys) {
        imputer(id, desChauffeurs);
      }
    }

    final noms = {
      for (final r in apercu.reglements) r.chauffeurId: r.chauffeurNom
    };
    return ArreteCompte(
      perimetre: widget.perimetre,
      perimetreId: widget.perimetreId,
      periodeDebut: debut,
      periodeFin: fin,
      totalRestitue: dispo.values.fold(0.0, (s, v) => s + v),
      lignes: [
        ...cotisations,
        for (final l in dettes)
          LigneArrete(
              document: l.document,
              documentId: l.documentId,
              chauffeurId: l.chauffeurId,
              chauffeurNom: l.chauffeurNom ?? noms[l.chauffeurId],
              vehiculeId: l.vehiculeId,
              immatriculation: l.immatriculation,
              dateDocument: l.dateDocument,
              montant: l.du - reste[_cleCreance(l)]!,
              resteApres: reste[_cleCreance(l)],
              sens: l.sens),
      ],
      reglements: [
        for (final id in fonds.keys)
          if (fonds[id]! > 0)
            ReglementArrete(
                chauffeurId: id,
                chauffeurNom: noms[id],
                totalCotisations: fonds[id]!,
                totalCreancesCompensees: fonds[id]! - dispo[id]!,
                partDettesCollectives: collectif[id],
                montantNet: dispo[id]!,
                reliquatReporte: cellesDe(id)
                    .fold(0.0, (s, l) => s + reste[_cleCreance(l)]!)),
      ],
      // Un arrêté par chauffeur ne règle pas les dettes collectives : elles ne
      // sont pas dans ses lignes, mais le décompte les rappelle.
      dettesRestantes: [
        if (!parVehicule)
          for (final d in apercu.dettesRestantes)
            if (d.estCollective && !(d.dateDocument?.isAfter(fin) ?? false)) d
      ],
      precedentDebut: apercu.precedentDebut,
      precedentFin: apercu.precedentFin,
      contraventionsSansChauffeur: apercu.contraventionsSansChauffeur,
      recettesAnnulees: apercu.recettesAnnulees,
    );
  }

  bool get _peutValider => _cotisationsChoisies.isNotEmpty;

  /// Vrai quand l'écran ne montre que des créances : rien à restituer, et le
  /// bouton doit le dire plutôt que réclamer une sélection impossible.
  bool get _aucuneCotisation =>
      _apercu != null && _apercu!.lignes.every((l) => !l.estCredit);

  void _basculer(LigneArrete l, bool coche) => setState(() {
        if (l.estCredit) {
          coche
              ? _cotisationsChoisies.add(l.documentId)
              : _cotisationsChoisies.remove(l.documentId);
        } else {
          coche
              ? _creancesChoisies.add(_cleCreance(l))
              : _creancesChoisies.remove(_cleCreance(l));
        }
      });

  /// Créances cochées, au format attendu par le serveur.
  List<Map<String, dynamic>> get _creancesSelection {
    final fin = _finDuFonds;
    return _apercu!.lignes
        .where((l) => !l.estCredit && _creChoisie(l) && !_posterieure(l, fin))
        .map((l) => {'document': l.document, 'documentId': l.documentId})
        .toList();
  }

  /// Le décompte que l'arrêté produirait avec les cases cochées, à remettre au
  /// chauffeur avant de valider. Calculé par le serveur sur la même sélection
  /// que [_confirmer] : le PDF et l'arrêté enregistré disent la même chose.
  Future<void> _telechargerPdf() async {
    setState(() => _telechargement = true);
    try {
      final bytes =
          await ref.read(tresorerieDatasourceProvider).getApercuArretePdf(
                perimetre: widget.perimetre,
                perimetreId: widget.perimetreId,
                periodeDebut: _debut,
                periodeFin: _fin,
                cotisationIds: _cotisationsChoisies.toList(),
                creances: _creancesSelection,
              );
      final nom = widget.libelle.replaceAll(RegExp(r'[^\w-]+'), '_');
      final path = await downloadBytesFile(
          bytes, 'apercu_decompte_$nom.pdf', 'application/pdf');
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text('Aperçu du décompte téléchargé'
                '${path != null ? '\n$path' : ''}')));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Échec du téléchargement : $e')));
      }
    } finally {
      if (mounted) setState(() => _telechargement = false);
    }
  }

  Future<void> _confirmer() async {
    setState(() => _submitting = true);
    try {
      final creances = _creancesSelection;
      // Le compte à débiter se déduit du mode : espèces → la caisse, mobile
      // money → le portefeuille. C'est le serveur qui le résout, sur les
      // comptes marqués par défaut ; l'écran n'a rien à désigner.
      await ref.read(tresorerieDatasourceProvider).arreter(
            perimetre: widget.perimetre,
            perimetreId: widget.perimetreId,
            periodeDebut: _debut,
            periodeFin: _fin,
            modePaiement: _mode,
            cotisationIds: _cotisationsChoisies.toList(),
            creances: creances,
          );
      // L'arrêté touche les créances, les cotisations et une caisse : tout ce
      // qui en dérive est périmé. Les familles sont invalidées sans argument —
      // n'en rafraîchir qu'un axe laisserait l'autre afficher l'avant.
      ref.invalidate(arretesProvider);
      ref.invalidate(comptesCourantsProvider);
      ref.invalidate(balanceAgeeProvider);
      ref.invalidate(balanceAgeeVehiculeProvider);
      ref.invalidate(creancesChauffeurProvider);
      ref.invalidate(creancesVehiculeProvider);
      ref.invalidate(releveChauffeurProvider);
      ref.invalidate(tresorerieSummaryProvider);
      ref.invalidate(bilanProvider);
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('Arrêté enregistré')));
        Navigator.pop(context, true);
      }
    } catch (e) {
      if (mounted) {
        setState(() => _submitting = false);
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Arrêté refusé : $e')));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final apercu = _apercu;
    final rien = apercu == null || apercu.lignes.isEmpty;
    final decompte = apercu == null ? null : _calculer(apercu);
    final totalNet = decompte?.totalRestitue ?? 0;

    return Scaffold(
      appBar: AppHeader(
        title: 'Arrêté — ${widget.libelle}',
        // Même condition que la validation : sans cotisation cochée il n'y a
        // pas de décompte à éditer.
        action: rien || _loading || !_peutValider
            ? null
            : AppHeaderAction(
                icon: Icons.picture_as_pdf_outlined,
                loading: _telechargement,
                onTap: _telechargement ? null : _telechargerPdf,
              ),
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 120),
        children: [
          Text('Fonds à restituer',
              style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                  color: AppColors.label)),
          const SizedBox(height: 2),
          // Le filtre porte sur le jour que la cotisation couvre, pas sur celui
          // où le chauffeur l'a payée : une cotisation de juillet réglée en août
          // se trouve sous juillet. Sans ce rappel, l'écart avec la caisse du
          // mois passe pour une erreur de calcul.
          Text('Mois de la cotisation, pas du versement',
              style: TextStyle(fontSize: 11, color: AppColors.hint)),
          const SizedBox(height: 6),
          MonthFilterPill(
            mois: _mois,
            annee: _annee,
            libelleVide: 'Tout le fonds détenu',
            onChanged: (m, a) {
              setState(() {
                _mois = m;
                _annee = a;
              });
              _chargerApercu();
            },
            // La croix ramène au fonds entier — l'état où ce que montre l'écran
            // correspond au solde annoncé par la liste des comptes courants.
            onEfface: () {
              setState(() {
                _mois = null;
                _annee = null;
              });
              _chargerApercu();
            },
          ),
          if (!_toutLeFonds) ...[
            const SizedBox(height: 6),
            // Côté créances, le mois ne borne que la fin : un dépôt doit pouvoir
            // éteindre une dette plus ancienne que lui. Le taire laissait croire que le
            // total des créances était celui du mois.
            Container(
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                  color: AppColors.headerButton,
                  borderRadius: BorderRadius.circular(10)),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Icon(Icons.info_outline_rounded,
                      size: 15, color: AppColors.label),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                        'Les créances antérieures à ce mois restent '
                        'compensables. Celles d\'après relèvent du prochain '
                        'arrêté.',
                        style: TextStyle(
                            fontSize: 11.5, color: AppColors.label, height: 1.3)),
                  ),
                ],
              ),
            ),
          ],
          const SizedBox(height: 16),
          if (_loading)
            const Padding(
                padding: EdgeInsets.only(top: 40),
                child: Center(child: CircularProgressIndicator()))
          else if (_erreur != null)
            _MessageCard('Impossible de calculer le décompte : $_erreur',
                Colors.red.shade900, AppColors.errorTint)
          else if (rien)
            _MessageCard(
                'Aucune cotisation ni créance sur cette période.',
                AppColors.label,
                AppColors.headerButton)
          else ...[
            Row(
              children: [
                Expanded(
                  child: Text('Lignes à restituer / compenser',
                      style: TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w600,
                          color: AppColors.label)),
                ),
                TextButton(
                    onPressed: _toutCocher,
                    style: TextButton.styleFrom(
                        minimumSize: Size.zero,
                        padding: const EdgeInsets.symmetric(horizontal: 8),
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap),
                    child: const Text('Tout', style: TextStyle(fontSize: 12.5), maxLines: 1, overflow: TextOverflow.ellipsis)),
                TextButton(
                    onPressed: _toutDecocher,
                    style: TextButton.styleFrom(
                        minimumSize: Size.zero,
                        padding: const EdgeInsets.symmetric(horizontal: 8),
                        tapTargetSize: MaterialTapTargetSize.shrinkWrap),
                    child: const Text('Rien', style: TextStyle(fontSize: 12.5), maxLines: 1, overflow: TextOverflow.ellipsis)),
              ],
            ),
            const SizedBox(height: 4),
            DecompteArreteView(
              arrete: decompte!,
              selection: SelectionDecompte(
                  lignes: apercu.lignes,
                  estCochee: (l) => l.estCredit ? _cotChoisie(l) : _creChoisie(l),
                  basculer: _basculer),
            ),
            const SizedBox(height: 8),
            if (totalNet > 0) ...[
              Text('Mode de versement',
                  style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                      color: AppColors.label)),
              const SizedBox(height: 6),
              SegmentedButton<String>(
                segments: const [
                  ButtonSegment(value: 'ESPECES', label: Text('Espèces')),
                  ButtonSegment(value: 'MOBILE_MONEY', label: Text('Mobile Money')),
                ],
                selected: {_mode},
                onSelectionChanged: (s) => setState(() => _mode = s.first),
              ),
            ],
          ],
        ],
      ),
      bottomNavigationBar: rien
          ? null
          : Padding(
              // La fenêtre est en edge-to-edge : la barre de navigation Android
              // (gestes ou trois boutons) se dessine par-dessus le bas de
              // l'écran et recouvrait le bouton. On lit viewPadding plutôt que
              // de compter sur SafeArea, qui s'appuie sur `padding` — ramené à
              // zéro dès qu'un clavier s'ouvre ou qu'un ancêtre l'a consommé.
              padding: EdgeInsets.fromLTRB(
                  16, 16, 16, 16 + MediaQuery.viewPaddingOf(context).bottom),
              child: FilledButton.icon(
                onPressed:
                    _submitting || _loading || !_peutValider ? null : _confirmer,
                icon: _submitting
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.check_rounded),
                label: Text(!_peutValider
                    ? (_aucuneCotisation
                        ? 'Aucune cotisation à restituer'
                        : 'Sélectionnez au moins une cotisation')
                    : totalNet > 0
                        ? 'Verser ${CurrencyFormatter.format(totalNet)}'
                        : 'Compenser (aucun versement)',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis),
                style:
                    FilledButton.styleFrom(minimumSize: const Size.fromHeight(48)),
              ),
            ),
    );
  }
}

class _MessageCard extends StatelessWidget {
  final String message;
  final Color fg;
  final Color bg;
  const _MessageCard(this.message, this.fg, this.bg);

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(14),
      decoration:
          BoxDecoration(color: bg, borderRadius: BorderRadius.circular(12)),
      child: Text(message, style: TextStyle(fontSize: 13, color: fg)),
    );
  }
}
