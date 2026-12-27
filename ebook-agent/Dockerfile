FROM python:3.11-slim
WORKDIR /app

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    HOST=0.0.0.0 \
    PORT=8000 \
    HF_HOME=/app/.cache/huggingface \
    ASSISTANT_SESSION_DB=/app/.local-data/sessions.sqlite3

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY backend ./backend
COPY data ./data

RUN useradd --create-home --shell /bin/sh ebook \
    && mkdir -p /app/.cache/huggingface /app/.local-data /app/.index \
    && chown -R ebook:ebook /app
USER ebook

EXPOSE 8000
CMD ["python", "-m", "backend.server"]
