CREATE INDEX idx_chat_room_message_id
    ON coffee_chat_message (cc_thread_id, cc_message_id);
