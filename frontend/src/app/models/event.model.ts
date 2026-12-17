/** Événement renvoyé par GET /api/events. */
export interface EventModel {
  id: number;
  title: string;
  description: string | null;
  date: string;
  startTime: string | null;
  city: string;
  place: string;
  source: string;
  tags: string[];
}
