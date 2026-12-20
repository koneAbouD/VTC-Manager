import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/theme/app_colors.dart';
import '../../../../core/utils/bytes_downloader.dart';
import '../../../../core/utils/currency_formatter.dart';
import '../../../../core/utils/envoi_pdf_whatsapp.dart';
import '../../../../core/widgets/app_header.dart';
import '../../../../core/widgets/detail_premium.dart' show PremiumButton;
import '../../../../core/widgets/envoi_recus_sheet.dart';
import '../../../../core/widgets/motif_annulation_dialog.dart';
import '../../domain/entities/compte_courant.dart';
import '../envoi_decompte_arrete.dart';
import '../providers/tresorerie_providers.dart';
import 'arretes_history_page.dart' show fmtDate;

/// Détail d'un arrêté : en-tête, synthèse, règlements par bénéficiaire et
/// lignes snapshot (cotisations créditées, créances compensées). Permet le
/// téléchargement du décompte PDF, son envoi par WhatsApp aux chauffeurs que
/// l'arrêté concerne, et l'annulation (avec motif).
class ArreteDetailPage extends ConsumerWidget {
  final int id;
  const ArreteDetailPage({super.key, required this.id});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final async = ref.watch(arreteDetailProvider(id));
    final arrete = async.valueOrNull;
    final annulable = arrete != null && arrete.statut == 'VALIDE';
    // Les destinataires du décompte se chargent avec la page : la feuille
    // d'envoi s'ouvre alors sans attendre le réseau.
    ref.watch(chauffeursArreteProvider(id));

    return Scaffold(
      appBar: AppHeader(
        title: 'Détail de l\'arrêté',
        // Les actions n'apparaissent qu'une fois l'arrêté chargé : un bouton
        // inerte pendant le chargement ne se distingue pas d'un bouton actif.
        action: arrete == null
            ? null
            : Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  AppHeaderAction(
                    icon: Icons.picture_as_pdf_outlined,
                    onTap: () => _telechargerPdf(context, ref),
                  ),
                  if (annulable) ...[
                    const SizedBox(width: 6),
                    AppHeaderAction(
                      icon: Icons.cancel_outlined,
                      onTap: () => _annuler(context, ref),
                    ),
                  ],
                ],
              ),
      ),
      body: async.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (e, _) => Center(
            child: Text('Impossible de charger l\'arrêté',
                style: TextStyle(color: AppColors.grey600))),
        data: (a) {
          final concernes = chauffeursConcernes(a).length;
          return ListView(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 100),
            children: [
              _Entete(arrete: a),
              const SizedBox(height: 12),
              _Synthese(arrete: a),
              // Un arrêté annulé n'atteste plus rien : son décompte ne part pas.
              if (!a.estAnnule && concernes > 0) ...[
                const SizedBox(height: 12),
                PremiumButton(
                  label: concernes > 1
                      ? 'Envoyer le décompte aux chauffeurs'
                      : 'Envoyer le décompte au chauffeur',
                  icon: Icons.send_outlined,
                  color: AppColors.success,
                  filled: false,
                  onPressed: () => _envoyerDecompte(context, ref, a),
                ),
              ],
              const SizedBox(height: 16),
              const _Section('Par chauffeur'),
              for (final r in a.reglements)
                _ReglementTile(reglement: r, repartition: a.repartition(r)),
              // Les mêmes rubriques que le PDF, dans le même ordre.
              for (final (titre, document, sens) in const [
                ('Cotisations versées', 'COTISATION', 'CREDIT'),
                ('Recettes compensées', 'RECETTE', 'DEBIT'),
                ('Contraventions compensées', 'CONTRAVENTION', 'DEBIT'),
                ('Pénalités compensées', 'PENALITE', 'DEBIT'),
              ])
                ..._rubrique(
                    titre,
                    a.lignes.where((l) =>
                        l.document == document &&
                        l.sens == sens &&
                        !l.estCollective)),
              ..._rubrique('Dettes collectives compensées',
                  a.lignes.where((l) => l.estCollective)),
              ..._restantes('Dettes restant dues', 'Reporté sur l\'arrêté suivant',
                  a.dettesRestantes.where((d) => !d.estCollective).toList()),
              ..._restantes(
                  'Dettes collectives restant dues',
                  a.perimetre == 'VEHICULE'
                      ? 'Reporté sur l\'arrêté suivant'
                      : 'À régler par l\'arrêté du véhicule',
                  a.dettesCollectivesRestantes),
            ],
          );
        },
      ),
    );
  }

  /// Dettes laissées ouvertes et leur total ; rien s'il n'y en a pas.
  List<Widget> _restantes(
      String titre, String libelleTotal, List<DetteRestanteArrete> dettes) {
    if (dettes.isEmpty) return const [];
    return [
      const SizedBox(height: 16),
      _Section('$titre (${dettes.length})'),
      for (final d in dettes) _DetteTile(dette: d),
      _TotalDettes(
          libelle: libelleTotal,
          total: dettes.fold(0.0, (s, d) => s + d.reste)),
    ];
  }

  /// Les lignes d'une rubrique, par date ; rien si l'arrêté n'en compte aucune.
  List<Widget> _rubrique(String titre, Iterable<LigneArrete> choisies) {
    final lignes = choisies.toList()
      ..sort((x, y) => (x.dateDocument ?? DateTime(9999))
          .compareTo(y.dateDocument ?? DateTime(9999)));
    if (lignes.isEmpty) return const [];
    return [
      const SizedBox(height: 16),
      _Section('$titre (${lignes.length})'),
      for (final l in lignes) _LigneTile(ligne: l),
    ];
  }

  /// Fait parvenir le décompte aux chauffeurs que l'arrêté concerne, par
  /// WhatsApp : une conversation à la fois, depuis une feuille qui retient qui
  /// a déjà été servi. Rien n'est enregistré côté serveur — c'est le guichetier
  /// qui envoie, et rien ne revient le confirmer.
  Future<void> _envoyerDecompte(
      BuildContext context, WidgetRef ref, ArreteCompte arrete) async {
    final datasource = ref.read(tresorerieDatasourceProvider);
    final List<ChauffeurArrete> contacts;
    try {
      contacts = await ref.read(chauffeursArreteProvider(id).future);
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text('Chauffeurs de l\'arrêté introuvables : $e'),
            backgroundColor: AppColors.error));
      }
      return;
    }
    if (!context.mounted) return;

    final envoi = EnvoiDecompte(
        arrete: arrete, telecharger: () => datasource.getArretePdf(id));
    await showEnvoiWhatsAppSheet<DestinataireDecompte>(
      context,
      titre: 'Envoyer le décompte',
      consigne: 'Pour chaque chauffeur, le décompte PDF est enregistré et '
          'WhatsApp s\'ouvre sur sa conversation, message prêt : '
          'joignez le PDF avec 📎, puis envoyez.',
      consigneTerminee:
          'Le décompte a été ouvert dans WhatsApp pour chaque chauffeur.',
      preparation: 'Préparation du décompte PDF…',
      destinataires: destinatairesDecompte(arrete, contacts),
      envoyer: (destinataire) async {
        final issue = await envoi.envoyer(destinataire);
        return switch (issue) {
          PdfIndisponible(:final motif) => motif,
          PdfEnregistre(conversationOuverte: false) =>
            "Décompte enregistré, mais WhatsApp n'a pas pu être ouvert sur cet appareil.",
          _ => null,
        };
      },
    );
  }

  Future<void> _telechargerPdf(BuildContext context, WidgetRef ref) async {
    try {
      final bytes =
          await ref.read(tresorerieDatasourceProvider).getArretePdf(id);
      final path = await downloadBytesFile(
          bytes, 'decompte_arrete_$id.pdf', 'application/pdf');
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text('Décompte téléchargé${path != null ? '\n$path' : ''}')));
      }
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Échec du téléchargement : $e')));
      }
    }
  }

  Future<void> _annuler(BuildContext context, WidgetRef ref) async {
    final motif = await showMotifAnnulationDialog(
      context,
      titre: 'Annuler l\'arrêté ?',
      message: 'Toutes les écritures de cet arrêté seront contre-passées : '
          'créances rouvertes, restitution annulée, cotisations rendues. '
          'Indiquez le motif.',
    );
    if (motif == null) return;
    try {
      await ref.read(tresorerieDatasourceProvider).annulerArrete(id, motif);
      // L'annulation rouvre des créances, rend des cotisations au fonds et
      // remet le versement en caisse : les mêmes vues qu'à la création sont
      // périmées, comptes courants compris.
      ref.invalidate(arreteDetailProvider(id));
      ref.invalidate(arretesProvider);
      ref.invalidate(comptesCourantsProvider);
      ref.invalidate(balanceAgeeProvider);
      ref.invalidate(balanceAgeeVehiculeProvider);
      ref.invalidate(creancesChauffeurProvider);
      ref.invalidate(creancesVehiculeProvider);
      ref.invalidate(releveChauffeurProvider);
      ref.invalidate(tresorerieSummaryProvider);
      ref.invalidate(bilanProvider);
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(const SnackBar(content: Text('Arrêté annulé')));
      }
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Annulation refusée : $e')));
      }
    }
  }
}

class _Entete extends StatelessWidget {
  final ArreteCompte arrete;
  const _Entete({required this.arrete});
  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
          color: AppColors.primaryTint, borderRadius: BorderRadius.circular(14)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(arrete.reference ?? 'Arrêté #${arrete.id}',
              style: TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.w700,
                  color: AppColors.primaryDark)),
          const SizedBox(height: 4),
          Text(
              '${arrete.perimetre == 'VEHICULE' ? 'Véhicule' : 'Chauffeur'}'
              '${arrete.perimetreLibelle != null ? ' · ${arrete.perimetreLibelle}' : ''}',
              style: TextStyle(fontSize: 12.5, color: AppColors.primaryDark)),
          const SizedBox(height: 2),
          Text(
              'Période ${fmtDate(arrete.periodeDebut)} → ${fmtDate(arrete.periodeFin)}'
              ' · arrêté le ${fmtDate(arrete.dateArrete)}',
              style: TextStyle(fontSize: 12, color: AppColors.primaryDark)),
          if (arrete.estAnnule) ...[
            const SizedBox(height: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
              decoration: BoxDecoration(
                  color: AppColors.errorTint,
                  borderRadius: BorderRadius.circular(8)),
              child: Text(
                  'ARRÊTÉ ANNULÉ'
                  '${arrete.motifAnnulation != null ? ' — ${arrete.motifAnnulation}' : ''}',
                  style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: Colors.red.shade900)),
            ),
          ],
        ],
      ),
    );
  }
}

class _Synthese extends StatelessWidget {
  final ArreteCompte arrete;
  const _Synthese({required this.arrete});
  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
          color: AppColors.surface,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: AppColors.border, width: 0.8)),
      child: Column(
        children: [
          // Le calcul se lit de haut en bas, comme sur le PDF : ce qui était
          // dû en entrant, ce qui a été déposé, ce que le dépôt a réglé, ce qui
          // est versé. Le reste dû vient après, à part : il ne se soustrait de
          // rien, il passe à l'arrêté suivant.
          if (arrete.totalReliquatAnterieur > 0)
            _row('Reste dû des périodes précédentes', arrete.totalReliquatAnterieur,
                Colors.red.shade900,
                aide: 'repris par cet arrêté'),
          _row('Cotisations versées', arrete.totalCotisations, AppColors.dark),
          if (arrete.totalCollectifCompense > 0) ...[
            _row('− Dettes collectives', arrete.totalCollectifCompense,
                Colors.orange.shade900,
                aide: 'partagées à parts égales entre les chauffeurs'),
            _row(
                '− Dettes individuelles',
                arrete.totalCompense - arrete.totalCollectifCompense,
                Colors.orange.shade900),
          ] else
            _row('− Dettes réglées avec ces cotisations', arrete.totalCompense,
                Colors.orange.shade900),
          const Divider(height: 18),
          _row('= Versé au chauffeur', arrete.totalRestitue,
              Colors.green.shade800,
              gras: true),
          if (arrete.totalReliquat > 0) ...[
            const Divider(height: 18),
            _row('Reste dû', arrete.totalReliquat, Colors.red.shade900,
                gras: true, aide: 'reporté sur l\'arrêté suivant'),
          ],
          if (arrete.resteNet != null) ...[
            const Divider(height: 18),
            _resteRow(arrete.resteNet!),
          ],
        ],
      ),
    );
  }

  /// Solde de compte courant du périmètre à ce jour : > 0 à restituer, < 0 dû.
  Widget _resteRow(double reste) {
    // Le compte AUJOURD'HUI, pas à la date de l'arrêté : des cotisations ou
    // des dettes ont pu naître depuis.
    final (label, couleur) = reste > 0
        ? ('Cotisations encore à rendre', Colors.green.shade800)
        : reste < 0
            ? ('Encore dû', Colors.red.shade900)
            : ('Compte soldé', AppColors.hint);
    return _row(label, reste.abs(), couleur, aide: 'situation du compte à ce jour');
  }

  Widget _row(String label, double montant, Color couleur,
      {bool gras = false, String? aide}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 2),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Flexible(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(label,
                    style: TextStyle(
                        fontSize: 13,
                        fontWeight: gras ? FontWeight.w700 : FontWeight.w500,
                        color: AppColors.dark)),
                if (aide != null)
                  Text(aide,
                      style:
                          TextStyle(fontSize: 10.5, color: AppColors.hint)),
              ],
            ),
          ),
          Text(CurrencyFormatter.format(montant),
              style: TextStyle(
                  fontSize: gras ? 15 : 13,
                  fontWeight: gras ? FontWeight.w700 : FontWeight.w600,
                  color: couleur)),
        ],
      ),
    );
  }
}

class _Section extends StatelessWidget {
  final String titre;
  const _Section(this.titre);
  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Text(titre,
          style: TextStyle(
              fontSize: 12.5,
              fontWeight: FontWeight.w700,
              color: AppColors.label)),
    );
  }
}

class _ReglementTile extends StatelessWidget {
  final ReglementArrete reglement;
  final RepartitionReglement repartition;
  const _ReglementTile({required this.reglement, required this.repartition});
  @override
  Widget build(BuildContext context) {
    final resteDu = reglement.reliquatReporte + repartition.resteCollectif;
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
          color: AppColors.surface,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: AppColors.border, width: 0.8)),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(reglement.chauffeurNom ?? 'Chauffeur #${reglement.chauffeurId}',
                    style: TextStyle(
                        fontSize: 13.5,
                        fontWeight: FontWeight.w600,
                        color: AppColors.dark)),
                const SizedBox(height: 2),
                Text(
                    [
                      if (reglement.reliquatAnterieur > 0)
                        'repris ${CurrencyFormatter.format(reglement.reliquatAnterieur)}',
                      'cotisations ${CurrencyFormatter.format(reglement.totalCotisations)}',
                      'dettes réglées ${CurrencyFormatter.format(reglement.totalCreancesCompensees)}',
                      if (repartition.partCollective > 0)
                        'part collective ${CurrencyFormatter.format(repartition.partCollective)}',
                      if (repartition.autres > 0)
                        'pour des collègues ${CurrencyFormatter.format(repartition.autres)}',
                      if (repartition.autres < 0)
                        'payé par un collègue ${CurrencyFormatter.format(-repartition.autres)}',
                    ].join(' · '),
                    style: TextStyle(fontSize: 11.5, color: AppColors.label)),
                if (resteDu > 0)
                  Text(
                      'reste dû ${CurrencyFormatter.format(resteDu)}, '
                      'reporté sur l\'arrêté suivant',
                      style: TextStyle(fontSize: 11.5, color: Colors.red.shade900)),
              ],
            ),
          ),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Text(CurrencyFormatter.format(reglement.montantNet),
                  style: TextStyle(
                      fontSize: 14,
                      fontWeight: FontWeight.w700,
                      color: reglement.aRestitution
                          ? Colors.green.shade800
                          : AppColors.hint)),
              Text(
                  reglement.aRestitution
                      ? 'versé${reglement.modePaiement != null ? ' · ${reglement.modePaiement == 'MOBILE_MONEY' ? 'Mobile Money' : 'Espèces'}' : ''}'
                      : 'rien à verser',
                  style: TextStyle(fontSize: 10.5, color: AppColors.hint)),
            ],
          ),
        ],
      ),
    );
  }
}

class _LigneTile extends StatelessWidget {
  final LigneArrete ligne;
  const _LigneTile({required this.ligne});

  String get _label => switch (ligne.document) {
        'COTISATION' => 'Cotisation',
        'RECETTE' => 'Recette',
        'PENALITE' => 'Pénalité',
        'CONTRAVENTION' => 'Contravention',
        _ => ligne.document,
      };

  @override
  Widget build(BuildContext context) {
    final credit = ligne.estCredit;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6, horizontal: 4),
      child: Row(
        children: [
          Icon(credit ? Icons.savings_rounded : Icons.receipt_long_rounded,
              size: 16, color: credit ? Colors.green.shade700 : Colors.orange.shade800),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                    ligne.immatriculation != null
                        ? '$_label · ${ligne.immatriculation}'
                        : _label,
                    style: TextStyle(fontSize: 13, color: AppColors.dark)),
                // Le jour du document plutôt que son identifiant technique ;
                // celui-ci ne reste qu'en repli si la date est introuvable.
                Text(
                    [
                      ligne.dateDocument != null
                          ? fmtDate(ligne.dateDocument)
                          : '#${ligne.documentId}',
                      if (ligne.estCollective) 'dette collective',
                    ].join(' · '),
                    style: TextStyle(fontSize: 11, color: AppColors.hint)),
              ],
            ),
          ),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Text('${credit ? '+' : '−'} ${CurrencyFormatter.format(ligne.montant)}',
                  style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                      color: credit ? Colors.green.shade800 : Colors.orange.shade900)),
              // Créance que l'arrêté n'a pas soldée : ce qu'elle doit encore,
              // pour qu'on ne la croie pas réglée.
              if (!credit && (ligne.resteApres ?? 0) > 0)
                Text('reste dû ${CurrencyFormatter.format(ligne.resteApres!)}',
                    style: TextStyle(fontSize: 11, color: Colors.red.shade900)),
            ],
          ),
        ],
      ),
    );
  }
}

/// Une créance laissée ouverte : ce qu'elle doit encore, et sur combien quand
/// elle a déjà été entamée.
class _DetteTile extends StatelessWidget {
  final DetteRestanteArrete dette;
  const _DetteTile({required this.dette});

  String get _label => switch (dette.document) {
        'RECETTE' => 'Recette',
        'PENALITE' => 'Pénalité',
        'CONTRAVENTION' => 'Contravention',
        _ => dette.document,
      };

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6, horizontal: 4),
      child: Row(
        children: [
          Icon(Icons.hourglass_bottom_rounded,
              size: 16, color: Colors.red.shade800),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                    dette.immatriculation != null
                        ? '$_label · ${dette.immatriculation}'
                        : _label,
                    style: TextStyle(fontSize: 13, color: AppColors.dark)),
                Text(
                    [
                      dette.dateDocument != null
                          ? fmtDate(dette.dateDocument)
                          : '#${dette.documentId}',
                      if (dette.estCollective) 'dette collective',
                    ].join(' · '),
                    style: TextStyle(fontSize: 11, color: AppColors.hint)),
              ],
            ),
          ),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Text(CurrencyFormatter.format(dette.reste),
                  style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                      color: Colors.red.shade900)),
              if (dette.entamee)
                Text('sur ${CurrencyFormatter.format(dette.montantDu!)}',
                    style: TextStyle(fontSize: 11, color: AppColors.hint)),
            ],
          ),
        ],
      ),
    );
  }
}

class _TotalDettes extends StatelessWidget {
  final String libelle;
  final double total;
  const _TotalDettes({required this.libelle, required this.total});

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(4, 6, 4, 0),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(libelle,
              style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w700,
                  color: AppColors.dark)),
          Text(CurrencyFormatter.format(total),
              style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w700,
                  color: Colors.red.shade900)),
        ],
      ),
    );
  }
}
