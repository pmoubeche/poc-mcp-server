--liquibase formatted sql

--changeset poc:dml-001-demo-events
-- Événements de démonstration (Rennes, Nantes, Paris), insérés une seule fois, à la création de la base.
-- Dates calculées ce jour-là (heure de Paris) : aujourd'hui, samedi et dimanche qui viennent, etc. Elles ne bougent
-- plus ensuite : pour les recaler sur la semaine en cours, voir « Base de données » dans le README.
-- Identifiants 1 à 11 fixés : AssistantServiceTest suppose que l'événement n° 1 est le concert de jazz à Rennes.
WITH day AS (
    SELECT today,
           today + (13 - EXTRACT(ISODOW FROM today)::int) % 7     AS saturday,
           today + (13 - EXTRACT(ISODOW FROM today)::int) % 7 + 1 AS sunday
    FROM (SELECT (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Paris')::date AS today) AS now
)
INSERT INTO event (id, source, title, description, event_date, start_time, city, place, tags)
SELECT demo.id, demo.source, demo.title, demo.description, demo.event_date, demo.start_time, demo.city, demo.place,
       demo.tags::jsonb
FROM day, LATERAL (VALUES
    (1, 'shotgun', 'Concert jazz au Jardin Moderne', 'Quartet de jazz manouche, entrée libre.',
        day.today, TIME '20:30', 'Rennes', 'Jardin Moderne', '["concert", "jazz"]'),
    (2, 'shotgun', 'Soirée électro', 'DJ sets techno et house jusqu''à 4 h.',
        day.saturday, TIME '23:00', 'Rennes', 'Ubu', '["soirée", "électro"]'),
    (3, 'instagram', 'Marché de créateurs', 'Artisans locaux, food trucks et ateliers pour enfants.',
        day.sunday, TIME '10:00', 'Rennes', 'Halle Martenot', '["marché", "famille"]'),
    (4, 'instagram', 'Expo photo « Bretagne sauvage »', 'Tirages grand format, visite guidée à 15 h.',
        day.today + 2, TIME '14:00', 'Rennes', 'Les Champs Libres', '["expo", "photo"]'),
    (5, 'shotgun', 'Concert pop-rock : Les Ondes', 'Release party du premier album, première partie locale.',
        day.saturday, TIME '20:30', 'Rennes', 'L''Étage', '["concert", "pop", "rock"]'),
    (6, 'shotgun', 'Stand-up : plateau d''humoristes', 'Cinq humoristes de la scène locale.',
        day.saturday, TIME '20:00', 'Rennes', 'Le Diapason', '["humour", "spectacle"]'),
    (7, 'shotgun', 'Concert rock', 'Trois groupes de rock indé.',
        day.saturday, TIME '21:00', 'Nantes', 'Le Ferrailleur', '["concert", "rock"]'),
    (8, 'instagram', 'Festival de courts-métrages', 'Sélection de films courts européens.',
        day.sunday, TIME '16:00', 'Nantes', 'Cinéma Katorza', '["cinéma", "festival"]'),
    (9, 'instagram', 'Visite nocturne du château', 'Visite contée à la lampe torche.',
        day.today + 5, TIME '21:30', 'Nantes', 'Château des ducs de Bretagne', '["visite", "famille"]'),
    (10, 'shotgun', 'Jam session blues', 'Scène ouverte, venez avec votre instrument.',
        day.today + 1, TIME '21:00', 'Paris', 'Caveau de la Huchette', '["concert", "blues"]'),
    (11, 'instagram', 'Salon du vinyle', 'Disquaires et collectionneurs.',
        day.sunday, TIME '11:00', 'Paris', 'La Bellevilloise', '["salon", "musique"]')
) AS demo (id, source, title, description, event_date, start_time, city, place, tags);

-- Les événements créés ensuite reçoivent 12, 13…
SELECT setval(pg_get_serial_sequence('event', 'id'), (SELECT max(id) FROM event));
