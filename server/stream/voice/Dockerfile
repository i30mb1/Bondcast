# Голос для сообщений зрителей (README.md). Тяжёлый образ для NVIDIA: собирается по просьбе из панели
# (POST /api/voice/install), а не на обычном старте. Скачивает 4,6 ГБ, в сеть ходит только сборка, сама служба — никогда.
#
# Порядок — от того, что меняется реже: правка app/ не скачивает заново ни PyTorch, ни модель.
# Строки [step …] и […%] в журнале сборки читает панель (panel/voice.js), названия шагов тоже там.
# Python 3.10 — на нём версии из requirements проверены на слух.
FROM python:3.10.21-slim-trixie

WORKDIR /srv

# pip с 25.1 продолжает оборванную загрузку с того же места
COPY requirements-torch.txt ./
RUN echo "[step 1/4]" && \
    pip install --no-cache-dir "pip==26.3.1" && \
    pip install --no-cache-dir --no-deps --resume-retries 50 --timeout 30 -r requirements-torch.txt

COPY models ./models
RUN echo "[step 2/4]" && python models/fetch.py models/mat-tts-v2.txt /models/mat-tts-v2
RUN echo "[step 3/4]" && python models/fetch.py models/ruaccent.txt /models/ruaccent

COPY requirements.txt ./
RUN echo "[step 4/4]" && \
    pip install --no-cache-dir --no-deps --resume-retries 50 --timeout 30 -r requirements.txt

COPY data ./data
COPY app ./app

# Моделям запрещено ходить за собой в сеть: всё уже здесь. Домашняя папка — /tmp, остальное только для чтения.
ENV HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1 HF_HUB_DISABLE_TELEMETRY=1 HF_HOME=/tmp/hf HOME=/tmp \
    PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
RUN python -m compileall -q app
USER 10001:10001
EXPOSE 8790

CMD ["python", "-m", "app.main"]
