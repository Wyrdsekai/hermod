package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;

/**
 * What the door of a machine that lends a device does for somebody: it lends it to them, takes it back when they give
 * it back, and says how it is. An offer of kind {@code service} for each device, whose {@code what} says the device's
 * sort and name. Whose the machine is, and whoever may manage what it lends and has a grant to use something of it, is
 * let in by that; anybody else only by a grant that names the device.
 */
final class DeviceWork implements TaskExecutor {

    private final Devices devices;

    DeviceWork(Devices devices) { this.devices = devices; }

    @Override
    public boolean handles(String taskType) { return taskType.equals(Devices.TASK); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        try {
            // Who asks, and from which machine, is what they signed; which device, the offer that they asked for.
            return TaskResult.ok(e.envelopeId(), devices.asked(j.offer().what(), e.personId(), e.machineId(), e.params()).toString(), 0);
        } catch (IllegalArgumentException wrong) {
            return TaskResult.fail(e.envelopeId(), wrong.getMessage());
        } catch (Devices.NotNow kind) {
            return TaskResult.fail(e.envelopeId(), "this device cannot be lent now: " + kind.getMessage());
        } catch (IOException wrong) {
            return TaskResult.fail(e.envelopeId(), "this device cannot be lent now");
        }
    }
}
