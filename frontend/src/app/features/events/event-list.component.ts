import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  afterRenderEffect,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { EventModel } from '../../models/event.model';
import { IconComponent } from '../../shared/components/icon/icon.component';
import { EventService } from '../../shared/services/event.service';
import { ChatStore } from '../../shared/store/chat.store';
import { EventViewStore } from '../../shared/store/event-view.store';

/**
 * Liste les événements du service simulé ; se recharge après chaque réponse de l'assistant.
 * Les liens de l'assistant (EventViewStore) la filtrent sur des résultats ou y montrent un événement.
 */
@Component({
  selector: 'app-event-list',
  imports: [DatePipe, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="list-header">
      <h1>Événements</h1>
      <span class="hint">Données simulées côté back-end : l'assistant les lit et propose des changements, que vous confirmez dans le chat.</span>
      <button type="button" class="refresh" (click)="load()" aria-label="Recharger" title="Recharger">
        <app-icon name="refresh" />
      </button>
    </div>

    @if (view.shownIds(); as ids) {
      <p class="filter">
        Résultats de l'assistant : {{ visible().length }} événement(s)
        <button type="button" class="link" (click)="view.showAll()">Tout afficher</button>
      </p>
    }

    @if (error()) {
      <p class="error">Impossible de charger les événements : le back-end est-il démarré ?</p>
    }

    <ul class="events">
      @for (event of visible(); track event.id) {
        <li
          class="event"
          [attr.data-event-id]="event.id"
          [class.created]="event.source === 'assistant'"
          [class.highlight]="event.id === view.highlightId()"
        >
          <div class="when">
            <span class="day">{{ event.date | date: 'EEE d MMM' }}</span>
            @if (event.startTime) {
              <span class="time">{{ event.startTime.slice(0, 5) }}</span>
            }
          </div>
          <div class="what">
            <strong>{{ event.title }}</strong>
            <span class="where">{{ event.place }} · {{ event.city }}</span>
            @if (event.description) {
              <span class="desc">{{ event.description }}</span>
            }
          </div>
          <div class="tags">
            @for (tag of event.tags; track tag) {
              <span class="tag">{{ tag }}</span>
            }
            <span class="tag source">{{ event.source }}</span>
          </div>
        </li>
      }
    </ul>
  `,
  styleUrl: './event-list.component.scss',
})
export class EventListComponent {
  private readonly eventService = inject(EventService);
  private readonly chatStore = inject(ChatStore);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly view = inject(EventViewStore);

  protected readonly events = signal<EventModel[]>([]);
  protected readonly error = signal(false);
  protected readonly visible = computed(() => {
    const ids = this.view.shownIds();
    return ids ? this.events().filter((event) => ids.includes(event.id)) : this.events();
  });

  constructor() {
    effect(() => {
      this.chatStore.answers();
      this.load();
    });
    // « Voir l'événement » : fait défiler jusqu'à lui une fois la liste affichée (rechargée si besoin).
    afterRenderEffect(() => {
      this.view.revision();
      const id = this.view.highlightId();
      if (id !== null) {
        this.host.nativeElement
          .querySelector(`[data-event-id="${id}"]`)
          ?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      }
    });
  }

  load(): void {
    this.eventService.findAll().subscribe({
      next: (events) => {
        this.events.set(events);
        this.error.set(false);
      },
      error: () => this.error.set(true),
    });
  }
}
