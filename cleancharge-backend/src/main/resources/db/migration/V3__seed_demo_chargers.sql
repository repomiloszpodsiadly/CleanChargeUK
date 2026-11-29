INSERT INTO cleancharge.chargers
    (id, name, locality, longitude, latitude, region_id, power_kw, connector, active)
VALUES
    ('demo-aberdeen-01', 'CleanCharge Demo Aberdeen 01', 'Aberdeen', -2.094300, 57.149700, 1, 50.00, 'CCS2', TRUE),
    ('demo-edinburgh-01', 'CleanCharge Demo Edinburgh 01', 'Edinburgh', -3.188300, 55.953300, 2, 150.00, 'CCS2', TRUE),
    ('demo-manchester-01', 'CleanCharge Demo Manchester 01', 'Manchester', -2.242600, 53.480800, 3, 150.00, 'CCS2', TRUE),
    ('demo-newcastle-upon-tyne-01', 'CleanCharge Demo Newcastle upon Tyne 01', 'Newcastle upon Tyne', -1.617800, 54.978300, 4, 50.00, 'CCS2', TRUE),
    ('demo-leeds-01', 'CleanCharge Demo Leeds 01', 'Leeds', -1.549100, 53.800800, 5, 120.00, 'CCS2', TRUE),
    ('demo-liverpool-01', 'CleanCharge Demo Liverpool 01', 'Liverpool', -2.991600, 53.408400, 6, 150.00, 'CCS2', TRUE),
    ('demo-cardiff-01', 'CleanCharge Demo Cardiff 01', 'Cardiff', -3.179100, 51.481600, 7, 22.00, 'TYPE_2', TRUE),
    ('demo-birmingham-01', 'CleanCharge Demo Birmingham 01', 'Birmingham', -1.890400, 52.486200, 8, 150.00, 'CCS2', TRUE),
    ('demo-nottingham-01', 'CleanCharge Demo Nottingham 01', 'Nottingham', -1.158100, 52.954800, 9, 50.00, 'CCS2', TRUE),
    ('demo-cambridge-01', 'CleanCharge Demo Cambridge 01', 'Cambridge', 0.121800, 52.205300, 10, 22.00, 'TYPE_2', TRUE),
    ('demo-bristol-01', 'CleanCharge Demo Bristol 01', 'Bristol', -2.587900, 51.454500, 11, 120.00, 'CCS2', TRUE),
    ('demo-southampton-01', 'CleanCharge Demo Southampton 01', 'Southampton', -1.404400, 50.909700, 12, 150.00, 'CCS2', TRUE),
    ('demo-london-01', 'CleanCharge Demo London 01', 'London', -0.127600, 51.507200, 13, 150.00, 'CCS2', TRUE),
    ('demo-brighton-01', 'CleanCharge Demo Brighton 01', 'Brighton', -0.137200, 50.822500, 14, 22.00, 'TYPE_2', TRUE)
ON CONFLICT (id) DO NOTHING;
