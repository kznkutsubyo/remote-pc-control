FROM python:3.12-slim
WORKDIR /app
COPY pc-phone-remote/*.py ./
COPY pc-phone-remote/web ./web
USER 65532:65532
EXPOSE 8080
CMD ["python", "-u", "relay_server.py"]
