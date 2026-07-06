package com.mepockets;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(MePocketsConfig.GROUP)
public interface MePocketsConfig extends Config
{
	String GROUP = "me-pockets";

	@ConfigItem(
		keyName = "enabled",
		name = "Play catch sound",
		description = "Play a sound when the Master Farmer catches you pickpocketing"
	)
	default boolean enabled()
	{
		return true;
	}

	@Range(
		min = 0,
		max = 100
	)
	@ConfigItem(
		keyName = "volume",
		name = "Volume",
		description = "Volume for the Master Farmer catch sound"
	)
	default int volume()
	{
		return 80;
	}
}
