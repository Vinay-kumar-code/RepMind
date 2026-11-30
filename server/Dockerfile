FROM python:3.13-slim
WORKDIR /app
RUN pip install --no-cache-dir gunicorn==27.0.1 && mkdir /data && chown 65532:65532 /data
COPY app.py wsgi.py ./
COPY web ./web
ENV REPMIND_DB=/data/repmind.sqlite3 PORT=8080
USER 65532:65532
VOLUME ["/data"]
EXPOSE 8080
CMD ["gunicorn", "--bind", "0.0.0.0:8080", "--preload", "--workers", "2", "--threads", "4", "wsgi:application"]
