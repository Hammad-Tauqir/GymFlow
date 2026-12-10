-- Runs once, on first initialisation of the postgres_data volume.
-- Creates a separate database for automated backend e2e tests so tests never touch dev data.
CREATE DATABASE gymflow_test;
