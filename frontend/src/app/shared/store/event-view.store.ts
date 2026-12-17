import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { ClientAction } from '../../models/message.model';

type EventViewState = {
  /** null : toute la liste ; sinon, seuls ces événements (résultats d'une recherche de l'assistant). */
  shownIds: number[] | null;
  /** Événement à mettre en évidence (après « Voir l'événement »). */
  highlightId: number | null;
  /** Incrémenté à chaque lien, pour refaire défiler même si l'événement visé n'a pas changé. */
  revision: number;
};

/** Ce que la liste des événements affiche, piloté par les liens de l'assistant (ClientAction). */
export const EventViewStore = signalStore(
  { providedIn: 'root' },
  withState<EventViewState>({ shownIds: null, highlightId: null, revision: 0 }),
  withMethods((store) => ({
    apply(link: ClientAction): void {
      if (link.type === 'SHOW_EVENTS') {
        patchState(store, { shownIds: link.eventIds, highlightId: null, revision: store.revision() + 1 });
      } else {
        // Montrer un événement : on enlève le filtre, qui pourrait le cacher.
        patchState(store, {
          shownIds: null,
          highlightId: link.eventIds[0] ?? null,
          revision: store.revision() + 1,
        });
      }
    },

    showAll(): void {
      patchState(store, { shownIds: null, highlightId: null });
    },
  })),
);
