# Playlist API

All endpoints require the existing `Authorization: Bearer <access-token>` header.
Playlists are private by default. Owners can invite existing users by username;
owners and invited collaborators can edit tracks. Only owners can invite/remove
collaborators or delete a playlist.

## Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/playlists` | List playlists visible to the current user |
| `POST` | `/api/playlists` | Create with `{"title":"..."}` |
| `GET` | `/api/playlists/{id}` | Read playlist metadata, collaborators, and ordered tracks |
| `DELETE` | `/api/playlists/{id}` | Delete an owned playlist |
| `POST` | `/api/playlists/{id}/collaborators` | Invite with `{"username":"..."}` |
| `DELETE` | `/api/playlists/{id}/collaborators/{username}` | Remove an invite |
| `POST` | `/api/playlists/{id}/tracks` | Add with `{"songId":1,"expectedVersion":0}` |
| `DELETE` | `/api/playlists/{id}/tracks/{songId}` | Remove with `{"expectedVersion":0}` |
| `PUT` | `/api/playlists/{id}/tracks/{songId}/position` | Move with `{"position":0,"expectedVersion":0}` |
| `GET` | `/api/playlists/{id}/events` | Subscribe to playlist updates as an SSE stream |

Track add/remove/move requests require a unique `Idempotency-Key` header. The
playlist version returned by reads and writes must be sent as `expectedVersion`
for the next track edit. The client retries once using the latest version when
it receives a stale-version conflict; if another edit races with that retry, it
returns `409 Conflict` and the client should reload before asking the user to retry.

Track order uses variable-length lowercase rank strings sorted lexicographically.
New playlists begin with `a`, `b`, ... `z`; additions at the end continue with
`za`, `zb`, etc. Middle inserts use a key between their neighbors. Most moves
update only the moved track's rank; if no key fits, the service rebalances the
playlist's ranks in one transaction. Playlist rows use JPA optimistic locking
so simultaneous collaborators cannot silently overwrite one another.

Successful edits publish Redis Pub/Sub events for every application instance.
The authenticated SSE stream sends heartbeats and reconnects/resynchronizes in
the client; stream access is rechecked against current owner/collaborator access.
