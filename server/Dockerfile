FROM node:22-alpine
WORKDIR /app
RUN addgroup -S cg && adduser -S cg -G cg && mkdir -p /data/uploads && chown -R cg:cg /data
COPY --chown=cg:cg package.json ./
COPY --chown=cg:cg src ./src
USER cg
ENV NODE_ENV=production HOST=0.0.0.0 PORT=8080 DB_PATH=/data/company_guard_server.db UPLOAD_DIR=/data/uploads
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --retries=3 CMD node -e "fetch('http://127.0.0.1:8080/api/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"
CMD ["node", "src/index.mjs"]
