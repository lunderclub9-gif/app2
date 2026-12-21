-- COMPANY GUARD V2 — Configuration Supabase Realtime
-- Les notifications instantanées accélèrent la synchro ; l'outbox SQLite reste la source durable.

ALTER PUBLICATION supabase_realtime ADD TABLE
    employees,
    vehicles,
    equipment,
    contracts,
    doc_attachments,
    tasks,
    appointments,
    stock_items,
    invoices,
    connected_devices;
