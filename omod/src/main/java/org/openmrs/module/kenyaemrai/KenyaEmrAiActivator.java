package org.openmrs.module.kenyaemrai;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.openmrs.module.ModuleActivator;

/**
 * Minimal module lifecycle hook for the AI orchestrator OMOD.
 */
public class KenyaEmrAiActivator implements ModuleActivator {

    private static final Log log = LogFactory.getLog(KenyaEmrAiActivator.class);

    @Override
    public void willRefreshContext() {
        log.info("KenyaEMR AI context refreshing");
    }

    @Override
    public void contextRefreshed() {
        log.info("KenyaEMR AI context refreshed");
    }

    @Override
    public void willStart() {
        log.info("KenyaEMR AI starting");
    }

    @Override
    public void started() {
        log.info("KenyaEMR AI started");
    }

    @Override
    public void willStop() {
        log.info("KenyaEMR AI stopping");
    }

    @Override
    public void stopped() {
        log.info("KenyaEMR AI stopped");
    }
}
