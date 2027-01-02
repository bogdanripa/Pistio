# Pistio friends server (server/). Deployed to Pironman app `pistio` by .github/workflows/deploy.yml;
# the static site (site/) is uploaded separately and shares the hostname.
FROM node:22-slim
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /srv
COPY server/package.json server/package-lock.json ./
RUN npm ci --omit=dev
COPY server/reports/*.sql ./reports/
COPY server/areaids.js server/founders.js server/areacache.js server/community.js server/places.js server/reactivation.js server/overview.js server/usermap.js server/visits.js server/campaigns.js server/server.js server/overpass.js server/shake.js server/apk.js server/testflight.js server/telemetry.js server/review.js server/testaccounts.js server/sessions.js server/rideshare.js server/lifecycle.js server/friendrequests.js server/push.js server/jobs.js server/http.js server/idtokens.js server/site.js server/accounts.js server/invites.js server/signups.js server/towns.js server/skidays.js server/whatsapp.js server/areadata.js server/locations.js server/shares.js server/daystart.js server/messages.js server/moderation.js server/problems.js server/pace.js server/groupchat.js server/receipts.js server/meetups.js server/versions.js server/groups.js server/notifyprefs.js server/reengage.js server/conditions.js server/briefing.js server/live.js server/liveboard.js server/resortpages.js server/livefetch.js server/livematch.js server/livereach.js server/liveparse.js server/livechild.js server/backup.js server/dbbackup.js server/maps.js server/arealist.js server/closedways.js server/foundslopes.js server/foundplaces.js server/extraplaces.js server/lupului.js server/areapoints.js server/webcams-seed.js server/texts.js server/events.js server/eventrules.js server/eventpages.js server/eventsubmit.js server/staff.js server/eventadmin.js server/partners.js ./
COPY server/strings/*.json ./strings/
COPY shared/catalog/skiareas.tsv server/towns.tsv ./
# Which builds of the apps this commit is (server/versions.js).
COPY androidApp/build.gradle.kts project.yml ./
COPY live-status/resorts ./live-status/resorts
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
