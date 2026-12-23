# Pistio friends server (server/). Deployed to Pironman app `pistio` by .github/workflows/deploy.yml;
# the static site (site/) is uploaded separately and shares the hostname.
FROM node:22-slim
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /srv
COPY server/package.json server/package-lock.json ./
RUN npm ci --omit=dev
COPY server/reports/*.sql ./reports/
<<<<<<< HEAD
COPY server/founders.js server/areacache.js server/community.js server/places.js server/reactivation.js server/overview.js server/server.js server/overpass.js server/shake.js server/apk.js server/testflight.js server/telemetry.js server/review.js server/testaccounts.js server/sessions.js server/rideshare.js server/lifecycle.js server/friendrequests.js server/push.js server/daystart.js server/messages.js server/moderation.js server/problems.js server/pace.js server/groupchat.js server/receipts.js server/versions.js server/groups.js server/notifyprefs.js server/reengage.js server/conditions.js server/briefing.js server/backup.js server/maps.js server/closedways.js server/areapoints.js server/webcams-seed.js server/texts.js server/events.js server/eventrules.js server/eventpages.js server/eventsubmit.js server/staff.js server/eventadmin.js server/events-seed.js ./
=======
COPY server/founders.js server/areacache.js server/community.js server/places.js server/reactivation.js server/server.js server/overpass.js server/shake.js server/apk.js server/testflight.js server/telemetry.js server/review.js server/testaccounts.js server/sessions.js server/rideshare.js server/lifecycle.js server/friendrequests.js server/push.js server/daystart.js server/messages.js server/moderation.js server/problems.js server/pace.js server/groupchat.js server/receipts.js server/versions.js server/groups.js server/notifyprefs.js server/reengage.js server/conditions.js server/briefing.js server/backup.js server/maps.js server/closedways.js server/areapoints.js server/webcams-seed.js server/texts.js server/events.js server/eventrules.js server/eventpages.js server/eventsubmit.js server/staff.js server/eventadmin.js ./
>>>>>>> 251a17a667234269a083fbdbafe55f585a0e7c78
COPY server/strings/*.json ./strings/
COPY shared/catalog/skiareas.tsv ./skiareas.tsv
ARG GIT_SHA=unknown
ENV GIT_SHA=$GIT_SHA PORT=80
EXPOSE 80
# Deploys: the new container must pass this before it takes traffic; the old one then gets SIGTERM and
# drains (server/lifecycle.js: in-flight requests finish, the pg pool closes) within Docker's 10 s stop
# timeout. Without the handler node as PID 1 ignored SIGTERM and was SIGKILLed mid-request.
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=10s --timeout=3s --start-period=10s \
  --start-interval=250ms \
  CMD curl -fsS http://localhost:80/api/health || exit 1
CMD ["node", "server.js"]
