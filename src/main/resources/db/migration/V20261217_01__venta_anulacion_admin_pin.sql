ALTER TABLE sede
    ADD COLUMN IF NOT EXISTS venta_anulacion_pin_hash VARCHAR(120),
    ADD COLUMN IF NOT EXISTS venta_anulacion_pin_intentos_fallidos INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS venta_anulacion_pin_bloqueado_hasta TIMESTAMP;
