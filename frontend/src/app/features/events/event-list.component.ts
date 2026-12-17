import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { EventModel } from '../../models/event.model';
import { IconComponent } from '../../shared/components/icon/icon.component';
import { EventService } from '../../shared/services/event.service';
import { ChatStore } from '../../shared/store/chat.store';

/** Liste les événements du service simulé ; se recharge après chaque réponse de l'assistant. */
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

    @if (error()) {
      <p class="error">Impossible de charger les événements : le back-end est-il démarré ?</p>
    }

    <ul class="events">
      @for (event of events(); track event.id) {
        <li class="event" [class.created]="event.source === 'assistant'">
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

  protected readonly events = signal<EventModel[]>([]);
  protected readonly error = signal(false);

  constructor() {
    effect(() => {
      this.chatStore.answers();
      this.load();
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
