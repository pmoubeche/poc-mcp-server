import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ChatWidgetComponent } from './features/chat/chat-widget.component';
import { EventListComponent } from './features/events/event-list.component';
import { IconComponent } from './shared/components/icon/icon.component';
import { ChatStore } from './shared/store/chat.store';

@Component({
  selector: 'app-root',
  imports: [ChatWidgetComponent, EventListComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="topnav">
      <span class="brand">POC assistant IA</span>
      <span class="stack">Angular · Spring AI · llama.cpp</span>
      <button
        type="button"
        class="chat-toggle"
        [attr.aria-pressed]="chatStore.open()"
        (click)="chatStore.toggleOpen()"
      >
        <app-icon name="message-circle" />
        Assistant IA
      </button>
    </header>

    <main>
      <app-event-list />
    </main>

    <app-chat-widget />
  `,
  styleUrl: './app.scss',
})
export class App {
  protected readonly chatStore = inject(ChatStore);
}
