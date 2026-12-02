ALTER TABLE push_devices
    DROP CHECK chk_push_devices_active_token,
    ADD CONSTRAINT chk_push_device_active_owner CHECK (
        (enabled = b'0' AND active_fcm_token IS NULL)
        OR (enabled = b'1' AND active_fcm_token IS NOT NULL AND active_fcm_token = fcm_token)
    );
