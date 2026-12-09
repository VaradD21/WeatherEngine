CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email VARCHAR(255) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    username VARCHAR(100),
    phone_number VARCHAR(30),
    role VARCHAR(20) NOT NULL DEFAULT 'USER'
);

ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS username VARCHAR(100);
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS phone_number VARCHAR(30);
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS role VARCHAR(20) NOT NULL DEFAULT 'USER';

CREATE TABLE IF NOT EXISTS user_health_profiles (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    has_asthma BOOLEAN DEFAULT false,
    has_allergies BOOLEAN DEFAULT false,
    has_skin_sensitivity BOOLEAN DEFAULT false,
    has_migraines BOOLEAN DEFAULT false,
    has_joint_pain BOOLEAN DEFAULT false,
    has_heat_sensitivity BOOLEAN DEFAULT false,
    aqi_threshold INT DEFAULT 100,
    uv_threshold INT DEFAULT 6,
    humidity_threshold INT DEFAULT 70,
    pollen_threshold VARCHAR(20) DEFAULT 'MODERATE',
    alerts_enabled BOOLEAN DEFAULT true,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS personas (
    id SERIAL PRIMARY KEY,
    code VARCHAR(50) UNIQUE NOT NULL,
    display_name VARCHAR(100) NOT NULL
);

CREATE TABLE IF NOT EXISTS user_personas (
    user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    persona_id INT REFERENCES personas(id),
    PRIMARY KEY (user_id, persona_id)
);

CREATE TABLE IF NOT EXISTS persona_widgets (
    id SERIAL PRIMARY KEY,
    persona_id INT REFERENCES personas(id),
    widget_code VARCHAR(50) NOT NULL,
    display_order INT NOT NULL,
    UNIQUE (persona_id, widget_code)
);

CREATE TABLE IF NOT EXISTS locations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    label VARCHAR(255),
    latitude NUMERIC(9, 6) NOT NULL,
    longitude NUMERIC(9, 6) NOT NULL,
    is_primary BOOLEAN DEFAULT false,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS alert_subscriptions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    location_id UUID NOT NULL REFERENCES locations(id) ON DELETE CASCADE,
    fcm_token VARCHAR(255) NOT NULL,
    active BOOLEAN DEFAULT true
);

CREATE TABLE IF NOT EXISTS alert_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    location_id UUID REFERENCES locations(id) ON DELETE CASCADE,
    alert_type VARCHAR(50) NOT NULL,
    sent_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS user_id UUID REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS headline VARCHAR(255);
ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS message TEXT;
ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS severity VARCHAR(20) DEFAULT 'WARNING';
ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS latitude DOUBLE PRECISION;
ALTER TABLE IF EXISTS alert_log ADD COLUMN IF NOT EXISTS longitude DOUBLE PRECISION;

CREATE TABLE IF NOT EXISTS user_preferences (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    widget_order TEXT,
    disabled_widgets TEXT,
    default_screen VARCHAR(50) DEFAULT 'home',
    temperature_unit VARCHAR(10) DEFAULT 'CELSIUS',
    school_start VARCHAR(10) DEFAULT '08:00',
    school_end VARCHAR(10) DEFAULT '15:00',
    simulation_opt_in BOOLEAN NOT NULL DEFAULT false,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

ALTER TABLE IF EXISTS user_preferences ADD COLUMN IF NOT EXISTS simulation_opt_in BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS user_location_history (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_meters REAL,
    hour_of_day INT NOT NULL,
    day_of_week INT NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_user_location_history_user_time ON user_location_history (user_id, recorded_at DESC);
CREATE INDEX IF NOT EXISTS idx_user_location_routine ON user_location_history (user_id, day_of_week, hour_of_day);
CREATE INDEX IF NOT EXISTS idx_locations_user_id ON locations(user_id);
CREATE INDEX IF NOT EXISTS idx_alert_subscriptions_user_id ON alert_subscriptions(user_id);
CREATE INDEX IF NOT EXISTS idx_alert_log_user_id ON alert_log(user_id);

CREATE TABLE IF NOT EXISTS conditional_alerts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    location_label VARCHAR(255) NOT NULL DEFAULT 'Current Location',
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    condition_type VARCHAR(50) NOT NULL,
    threshold_value DOUBLE PRECISION,
    time_window VARCHAR(30) NOT NULL DEFAULT 'TOMORROW',
    active BOOLEAN NOT NULL DEFAULT true,
    cooldown_hours INT NOT NULL DEFAULT 6,
    last_triggered_at TIMESTAMP WITH TIME ZONE,
    expires_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    start_at TIMESTAMP WITH TIME ZONE,
    end_at TIMESTAMP WITH TIME ZONE,
    context_reason VARCHAR(500),
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    last_evaluated_at TIMESTAMP WITH TIME ZONE
);

ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS timezone VARCHAR(64) NOT NULL DEFAULT 'UTC';
ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS start_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS end_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS context_reason VARCHAR(500);
ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE IF EXISTS conditional_alerts ADD COLUMN IF NOT EXISTS last_evaluated_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_conditional_alerts_user_active ON conditional_alerts(user_id, active);

CREATE TABLE IF NOT EXISTS notification_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reminder_id UUID REFERENCES conditional_alerts(id) ON DELETE SET NULL,
    alert_type VARCHAR(50) NOT NULL,
    title VARCHAR(255) NOT NULL,
    message TEXT NOT NULL,
    location_label VARCHAR(255) NOT NULL DEFAULT 'Current Location',
    is_simulated BOOLEAN NOT NULL DEFAULT false,
    acknowledged BOOLEAN NOT NULL DEFAULT false,
    is_read BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    acknowledged_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_notification_events_user_pending ON notification_events(user_id, acknowledged, created_at DESC);

CREATE TABLE IF NOT EXISTS simulation_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    created_by_admin_id UUID REFERENCES users(id) ON DELETE SET NULL,
    event_type VARCHAR(50) NOT NULL,
    severity VARCHAR(30) NOT NULL DEFAULT 'WARNING',
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    location_label VARCHAR(255) NOT NULL DEFAULT 'Test Location',
    active BOOLEAN NOT NULL DEFAULT true,
    starts_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS admin_audit_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    action VARCHAR(100) NOT NULL,
    details TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);
