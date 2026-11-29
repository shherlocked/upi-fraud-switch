package com.upiswitch.switchapi.event;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Pub/Sub destination for events, bound to {@code pubsub.*}. Only used with the gcp profile. */
@ConfigurationProperties(prefix = "pubsub")
public class PubSubProperties {

	/** GCP project that owns the topic; defaults to the environment's GOOGLE_CLOUD_PROJECT. */
	private String projectId;

	private String topic = "transaction-events";

	public String getProjectId() {
		return projectId;
	}

	public void setProjectId(String projectId) {
		this.projectId = projectId;
	}

	public String getTopic() {
		return topic;
	}

	public void setTopic(String topic) {
		this.topic = topic;
	}

}
