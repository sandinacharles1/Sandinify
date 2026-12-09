UPDATE playlist_tracks
SET order_key = TRANSLATE(order_key, '0123456789', 'abcdefghij');
