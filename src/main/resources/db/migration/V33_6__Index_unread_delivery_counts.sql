CREATE INDEX idx_chat_receiver_unread_room
    ON coffee_chat_message (receiver_id, is_read, cc_thread_id);
