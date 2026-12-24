FROM ubuntu:24.04@sha256:541f4bc68ba6724c7bbf055e3f8e9fd1be134f690a5521a22e7904249ed82f09
RUN mkdir -p /data/hostia && chmod 700 /data/hostia && chown 10001:10001 /data/hostia
COPY LICENSE /usr/share/doc/hostia/LICENSE
COPY hostia-hub /usr/local/bin/hostia-hub
RUN chmod 755 /usr/local/bin/hostia-hub
ENV XDG_DATA_HOME=/data
USER 10001:10001
ENTRYPOINT ["/usr/local/bin/hostia-hub"]
