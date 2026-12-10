# syntax=docker/dockerfile:1
#
# Targets:
#   build   - all dependencies + compiled app. Also used by the compose `migrate` job
#             (`npx prisma migrate deploy`), because the Prisma CLI is a dev dependency.
#   runtime - production dependencies + compiled app only, runs as the non-root `node` user.

FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# `prisma generate` never connects to the database, but prisma.config.ts requires DATABASE_URL to be set.
RUN DATABASE_URL="postgresql://build:build@localhost:5432/build" npx prisma generate \
 && npm run build

FROM node:24-alpine AS runtime
ENV NODE_ENV=production
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev && npm cache clean --force
COPY --from=build /app/dist ./dist
USER node
EXPOSE 3000
CMD ["node", "dist/main.js"]
