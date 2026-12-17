import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ChatWidgetComponent } from './features/chat/chat-widget.component';
import { EventListComponent } from './features/events/event-list.component';
import { IconComponent } from './shared/components/icon/icon.component';
import { AuthStore } from './shared/store/auth.store';
import { ChatStore } from './shared/store/chat.store';

@Component({
  selector: 'app-root',
  imports: [ChatWidgetComponent, EventListComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="topnav">
      <span class="brand">POC assistant IA</span>
      <span class="stack">Angular · Spring AI · llama.cpp</span>
      <span class="account">
        @if (authStore.user(); as user) {
          <span class="who" [title]="'Droits : ' + user.rights.join(', ')">{{ user.name }}</span>
          <button type="button" class="link" (click)="logout()">Se déconnecter</button>
        } @else if (authStore.checked()) {
          <button type="button" class="link" (click)="authStore.login()">Se connecter</button>
        }
      </span>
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
  protected readonly authStore = inject(AuthStore);

  /** La conversation appartient à l'utilisateur : on repart d'une conversation vide. */
  protected logout(): void {
    this.authStore.logout();
    this.chatStore.newConversation();
  }
}
